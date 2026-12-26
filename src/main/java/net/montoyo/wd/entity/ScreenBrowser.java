package net.montoyo.wd.entity;

/**
 * Operations used by the shared screen code. Dedicated servers keep a null view
 * and can load the screen classes without linking CEF or any client renderer.
 */
public interface ScreenBrowser {
    void loadURL(String url);
    void releaseView();
    void setFocus(boolean focused);
    void sendMouseMove(int x, int y);
    void sendMousePress(int x, int y, int button);
    void sendMouseRelease(int x, int y, int button);
    void sendKeyPress(int key, long scan, int modifiers);
    void sendKeyRelease(int key, long scan, int modifiers);
    void sendKeyTyped(char ch, int modifiers);
}
