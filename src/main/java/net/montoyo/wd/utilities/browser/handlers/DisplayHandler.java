package net.montoyo.wd.utilities.browser.handlers;

import net.montoyo.wd.WebDisplays;
import net.montoyo.wd.client.ClientProxy;
import net.montoyo.wd.utilities.browser.handlers.js.Scripts;
import net.montoyo.wd.entity.ScreenBlockEntity;
import net.montoyo.wd.net.WDNetworkRegistry;
import net.montoyo.wd.net.server_bound.C2SMessageMinepadUrl;
import org.cef.CefSettings;
import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.cef.handler.CefDisplayHandler;

public class DisplayHandler implements CefDisplayHandler {


    public static final CefDisplayHandler INSTANCE = new DisplayHandler();

    @Override
    public void onAddressChange(CefBrowser browser, CefFrame cefFrame, String url) {
        if (!(browser instanceof net.montoyo.wd.utilities.browser.WDClientBrowser wd)
                || wd.isReleased() || cefFrame == null || !cefFrame.isMain() || url == null) return;
        net.minecraft.client.Minecraft.getInstance().execute(() -> {
            if (wd.isReleased() || net.minecraft.client.Minecraft.getInstance().level == null) return;
            ClientProxy proxy = (ClientProxy) WebDisplays.PROXY;
            for (ClientProxy.PadData pd : proxy.getPads()) {
                if (pd.view == browser && System.currentTimeMillis() - pd.lastSent() >= 1000) {
                    if (WebDisplays.isSiteBlacklisted(url)) pd.view.loadURL(WebDisplays.BLACKLIST_URL);
                    else {
                        pd.updateTime();
                        WDNetworkRegistry.sendToServer(new C2SMessageMinepadUrl(pd.id, url));
                    }
                    break;
                }
            }
            ScreenBlockEntity owner = wd.getBe();
            if (owner != null && !owner.isRemoved()) owner.updateClientSideURL(wd, url);
            browser.executeJavaScript(Scripts.POINTER_LOCK, "WebDisplays", 0);
        });
    }

    @Override
    public void onTitleChange(CefBrowser cefBrowser, String s) {
    }

    @Override
    public boolean onTooltip(CefBrowser cefBrowser, String s) {
        return false;
    }

    @Override
    public void onStatusMessage(CefBrowser cefBrowser, String s) {
    }

    @Override
    public boolean onConsoleMessage(CefBrowser cefBrowser, CefSettings.LogSeverity logSeverity, String s, String s1, int i) {
        return false;
    }

    @Override
    public boolean onCursorChange(CefBrowser cefBrowser, int i) {
        return false;
    }
}
