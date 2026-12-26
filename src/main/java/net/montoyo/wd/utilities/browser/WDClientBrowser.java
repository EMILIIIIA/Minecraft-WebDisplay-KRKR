package net.montoyo.wd.utilities.browser;

import com.cinemamod.mcef.MCEFBrowser;
import com.cinemamod.mcef.MCEFClient;
import net.montoyo.wd.entity.ScreenBlockEntity;
import net.montoyo.wd.entity.ScreenData;
import org.cef.event.CefMouseEvent;
import net.montoyo.wd.utilities.browser.handlers.js.queries.ElementCenterQuery;
import net.montoyo.wd.utilities.browser.handlers.js.JSQueryHandler;
import net.montoyo.wd.utilities.data.BlockSide;

import java.util.HashMap;

public class WDClientBrowser extends MCEFBrowser implements WDBrowser, net.montoyo.wd.entity.ScreenBrowser {
    public interface GameInput {
        void mouse(int x,int y,int button,boolean wheel);
        void key(int key,boolean down,boolean typed);
        default void idleHover(boolean active) {}
    }
    public GameInput gameInput;
    public net.montoyo.wd.gal.StoryState storyState;

    // CEF off-screen buffers contain page pixels only. Keep the actual
    // pointer in view coordinates, separate from the last click/drag.
    private int laserX, laserY;
    private long laserUntil, nextIdleMove;
    private boolean localLaser;
    public int laserX() { return laserX; }
    public int laserY() { return laserY; }
    public boolean laserVisible() { return !isReleased() && laserUntil > net.minecraft.Util.getMillis(); }

    public void laser(ScreenData face, int x, int y, boolean local) {
        if (isReleased() || face.browser != this || x < 0 || y < 0
                || x >= (face.rotation.isVertical ? face.resolution.y : face.resolution.x)
                || y >= (face.rotation.isVertical ? face.resolution.x : face.resolution.y)) return;
        long now = net.minecraft.Util.getMillis();
        boolean visible = now < laserUntil;
        if (!local && visible && localLaser) return;
        boolean entered = !visible || local != localLaser;
        boolean moved = entered || x != laserX || y != laserY;
        laserX = x; laserY = y;
        localLaser = local;
        laserUntil = now + 1200L;
        if (!moved && now < nextIdleMove) return;
        nextIdleMove = now + 400L;
        if (entered) setFocus(true);
        face.lastMousePos.x = x;
        face.lastMousePos.y = y;
        // A hover never invokes GameInput.mouse, which is reserved for
        // ordered clicks and wheel inputs. Preserve CEF's native drag state.
        super.sendMouseMove(x, y);
        // Chromium or SDL may coalesce identical coordinates. A game can
        // refresh its menu using its own cursor without moving to a neighbour.
        if (!moved && gameInput != null) gameInput.idleHover(true);
    }

    public void endLaser() {
        if (laserUntil == 0) return;
        laserUntil = 0;
        localLaser = false;
        if (!isReleased()) {
            if (gameInput != null) gameInput.idleHover(false);
            sendMouseEvent(new CefMouseEvent(CefMouseEvent.MOUSE_EXIT, laserX, laserY, 0, 0, 0));
        }
    }

    @Override public void sendMousePress(int x,int y,int button) {
        if (gameInput==null) {
            if (button != 1) armLink();
            super.sendMousePress(x,y,button);
        }
        else gameInput.mouse(x,y,button,false);
    }
    @Override public void sendMouseRelease(int x,int y,int button) {
        // Story clicks are atomic. Only the ordered apply path sends the pair.
        if (gameInput==null) {
            if (button != 1) armLink();
            super.sendMouseRelease(x,y,button);
        }
    }
    @Override public void sendKeyPress(int key,long scan,int modifiers) {
        if (gameInput==null) {
            armLink();
            super.sendKeyPress(key,scan,modifiers);
        }
        else gameInput.key(key,true,false);
    }
    @Override public void sendKeyRelease(int key,long scan,int modifiers) {
        if (gameInput==null) super.sendKeyRelease(key,scan,modifiers);
        else gameInput.key(key,false,false);
    }
    @Override public void sendKeyTyped(char ch,int modifiers) {
        if (gameInput==null) super.sendKeyTyped(ch,modifiers);
        else gameInput.key(ch,true,true);
    }
    @Override public void sendMouseWheel(int x,int y,double wheel,int modifiers) {
        if (gameInput==null) super.sendMouseWheel(x,y,wheel,modifiers);
        else gameInput.mouse(x,y,(int)Math.clamp(Math.round(wheel),-10L,10L),true);
    }

    ElementCenterQuery focusedEl = new ElementCenterQuery("ActiveElement", "document.activeElement");
    ElementCenterQuery pointerLockEl =
            new ElementCenterQuery("PointerElement", "document.pointerLockElement")
                    .addAdditional("unadjust", "document.webdisplays__unadjustPointerMotion")
            ;
    HashMap<String, JSQueryHandler> handlerHashMap = new HashMap<>();

    ScreenBlockEntity be;
    BlockSide side;

    public WDClientBrowser(MCEFClient client, String url, boolean transparent) {
        super(client, url, transparent);
    }

    @Override
    public HashMap<String, JSQueryHandler> queryHandlers() {
        return handlerHashMap;
    }

    @Override
    public ElementCenterQuery focusedElement() {
        return focusedEl;
    }

    @Override
    public ElementCenterQuery pointerLockElement() {
        return pointerLockEl;
    }

    @Override
    public void setBe(ScreenBlockEntity blockEntity, BlockSide side) {
        this.be = blockEntity;
        this.side = side;
    }

    @Override
    public ScreenBlockEntity getBe() {
        return be;
    }

    @Override
    public BlockSide getSide() {
        return side;
    }

    // CEF creation is asynchronous. Calling close(true) before the native handle exists
    // permanently sets JCEF's isClosing flag without ever closing the future browser.
    private static final java.util.Set<WDClientBrowser> owned = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private volatile boolean created, released, closed;
    private int readyTicks;
    private final java.util.concurrent.atomic.AtomicReference<String> pendingLink = new java.util.concurrent.atomic.AtomicReference<>();
    private final java.util.concurrent.atomic.AtomicLong linkInput = new java.util.concurrent.atomic.AtomicLong();
    private void armLink() {
        if (be != null && !isReleased()) linkInput.set(System.nanoTime());
    }

    // Limit page requests to one HTTP(S) destination per recent input.
    // No script, local protocol or external OS window is accepted here.
    public boolean openLink(String url) {
        long input = linkInput.get();
        if (input == 0 || System.nanoTime() - input > 2_000_000_000L
                || isReleased() || url == null || url.length() > 8192) return false;
        try {
            var uri = java.net.URI.create(url);
            if (uri.getHost() == null || uri.getRawUserInfo() != null ||
                    !("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))) return false;
        } catch (IllegalArgumentException invalid) { return false; }
        return linkInput.compareAndSet(input, 0) && pendingLink.compareAndSet(null, url);
    }

    public static final org.cef.handler.CefLoadHandlerAdapter LINKS = new org.cef.handler.CefLoadHandlerAdapter() {
        private void install(org.cef.browser.CefBrowser browser, org.cef.browser.CefFrame frame) {
            if (!(browser instanceof WDClientBrowser view) || view.isReleased() || view.getBe() == null
                    || view.gameInput != null || frame == null || !frame.isMain()) return;
            String url = frame.getURL();
            if (url != null && (url.startsWith("https://") || url.startsWith("http://")))
                frame.executeJavaScript(net.montoyo.wd.utilities.browser.handlers.js.Scripts.SCREEN_LINKS, "WebDisplay-Links", 0);
        }
        @Override public void onLoadStart(org.cef.browser.CefBrowser browser, org.cef.browser.CefFrame frame,
                                          org.cef.network.CefRequest.TransitionType transition) {
            if (browser instanceof WDClientBrowser view && frame != null && frame.isMain()) {
                view.linkInput.set(0);
                view.pendingLink.set(null);
            }
            install(browser, frame);
        }
        @Override public void onLoadEnd(org.cef.browser.CefBrowser browser, org.cef.browser.CefFrame frame, int status) {
            install(browser, frame);
        }
    };
    private boolean closing;
    private volatile net.minecraft.world.level.Level world;

    public static final org.cef.handler.CefLifeSpanHandlerAdapter LIFETIME =
            new org.cef.handler.CefLifeSpanHandlerAdapter() {
        @Override
        public void onAfterCreated(org.cef.browser.CefBrowser browser) {
            if (browser instanceof WDClientBrowser wd) {
                wd.created = true;
                // This callback runs inside native creation. Never destroy the view reentrantly.
            }
        }

        @Override
        public boolean doClose(org.cef.browser.CefBrowser browser) {
            return browser.doClose();
        }

        @Override
        public boolean onBeforePopup(org.cef.browser.CefBrowser browser, org.cef.browser.CefFrame frame,
                                     String url, String name) {
            if (!(browser instanceof WDClientBrowser wd)) return false;
            // A WebDisplays screen has no window for a second tab. Keep links in its managed view.
            if (wd.getBe() != null) wd.openLink(url);
            else if (!wd.isReleased() && url != null && (url.startsWith("https://") || url.startsWith("http://")))
                wd.pendingLink.compareAndSet(null, url);
            return true;
        }
    };

    public void manage() {
        world = net.minecraft.client.Minecraft.getInstance().level;
        owned.add(this);
    }

    public static void closeWorld(net.minecraft.world.level.Level level) {
        for (WDClientBrowser wd : owned) if (level == null || wd.world == level) wd.releaseView();
    }

    public static void tickOwned(net.minecraft.world.level.Level current) {
        for (WDClientBrowser wd : owned) {
            if (!wd.created && !wd.closed && wd.getIdentifier() > 0) wd.created = true;
            if (wd.created && wd.readyTicks < 3) ++wd.readyTicks;
            if (wd.released) {
                if (wd.readyTicks >= 3) wd.finishClose();
                continue;
            }
            if (wd.laserUntil != 0 && !wd.laserVisible()) wd.endLaser();
            var owner = wd.be;
            if (current == null || wd.world != current || (owner != null &&
                    (owner.isRemoved() || owner.getLevel() != current || !owner.isLoaded()
                    || owner.getScreen(wd.side) == null || owner.getScreen(wd.side).browser != wd))) {
                wd.releaseView();
            } else if (!wd.closed && wd.pendingLink.get() != null) {
                // Defer navigation until the native popup callback has returned.
                String url = wd.pendingLink.getAndSet(null);
                if (url != null && wd.gameInput == null && (owner == null ||
                        net.montoyo.wd.gal.GalClient.url(owner.getScreen(wd.side)) == null))
                    wd.loadURL(net.montoyo.wd.WebDisplays.applyBlacklist(url));
            }
        }
    }

    public boolean hasClosed() { return closed; }
    public boolean isReleased() { return released || closed; }
    public static int openViewCount() { return owned.size(); }

    public static void release(org.cef.browser.CefBrowser browser) {
        if (browser instanceof WDClientBrowser wd) wd.releaseView();
        else if (browser != null) browser.close(true);
    }

    @Override
    public void releaseView() {
        if (released || closed) return;
        released = true;
        pendingLink.set(null);
        linkInput.set(0);
        be = null;
        side = null;
        world = null;
        setCursorChangeListener(id -> {});
        if (readyTicks >= 3) finishClose();
    }

    private void finishClose() {
        if (closed || closing) return;
        closing = true;
        try {
            executeJavaScript("document.querySelectorAll('audio,video,bwp-video').forEach(v=>{try{v.muted=true;v.pause()}catch(e){}})",
                    "WebDisplays", 0);
        } finally {
            // Closing the entire browser also stops cross-origin frames and Web Audio.
            super.close(true);
        }
    }

    @Override
    public synchronized void onBeforeClose() {
        closed = true;
        owned.remove(this);
        world = null;
        super.onBeforeClose();
    }
}
