package net.montoyo.wd.client.gui.controls;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.language.I18n;
import net.montoyo.wd.client.audio.ScreenVolume;
import net.montoyo.wd.entity.ScreenBlockEntity;
import net.montoyo.wd.utilities.data.BlockSide;
import org.lwjgl.glfw.GLFW;

/** A local monitor control. It doesn't require permission to edit the shared screen. */
public final class VolumeSlider extends BasicControl {
    private final ScreenBlockEntity panel;
    private final BlockSide face;
    private final int width;
    private int value;
    private boolean dragging, focused;

    public VolumeSlider(ScreenBlockEntity panel, BlockSide face, int x, int y, int width) {
        this.panel = panel;
        this.face = face;
        this.width = width;
        setPos(x,y);
        value = ScreenVolume.get(panel,face);
    }
    @Override public int getWidth() { return width; }
    @Override public int getHeight() { return 16; }
    private boolean inside(double mx,double my) {
        return mx >= x && mx < x+width && my >= y && my < y+getHeight();
    }
    private void change(int next) {
        value = Math.clamp(next,0,100);
        ScreenVolume.set(panel,face,value);
    }
    private void move(double mx) {
        change((int)Math.round(100*(mx-x-3)/(width-6)));
    }
    @Override public boolean mouseClicked(double mx,double my,int button) {
        if (button!=0 || !inside(mx,my)) { unfocus(); return false; }
        focused=dragging=true;
        move(mx);
        return true;
    }
    @Override public boolean mouseClickMove(double mx,double my,int button,double dx,double dy) {
        if (!dragging || button!=0) return false;
        move(mx);
        return true;
    }
    @Override public boolean mouseReleased(double mx,double my,int button) {
        if (button!=0 || !dragging) return false;
        move(mx);
        dragging=false;
        ScreenVolume.save();
        return true;
    }
    @Override public boolean keyDown(int key,int scan,int modifiers) {
        if (!focused) return false;
        switch(key) {
            case GLFW.GLFW_KEY_LEFT, GLFW.GLFW_KEY_DOWN -> change(value-1);
            case GLFW.GLFW_KEY_RIGHT, GLFW.GLFW_KEY_UP -> change(value+1);
            case GLFW.GLFW_KEY_HOME -> change(0);
            case GLFW.GLFW_KEY_END -> change(100);
            default -> { return false; }
        }
        return true;
    }
    @Override public boolean keyUp(int key,int scan,int modifiers) {
        if (focused) ScreenVolume.save();
        return false;
    }
    @Override public void unfocus() {
        focused=dragging=false;
        ScreenVolume.save();
    }
    @Override public void destroy() { unfocus(); }
    @Override public void draw(GuiGraphics g,int mx,int my,float partial) {
        int thumb=x+3+Math.round((width-6)*value/100f);
        boolean bright=focused||inside(mx,my);
        g.fill(x,y,x+width,y+16,bright?0xffb5e9ff:0xff708599);
        g.fill(x+1,y+1,x+width-1,y+15,0xff111a24);
        g.fill(x+1,y+1,thumb,y+15,0xff235778);
        int handle=bright?0xff8be7ff:0xff5db2da;
        g.fill(thumb-2,y+1,thumb+2,y+3,handle);
        g.fill(thumb-1,y+3,thumb+1,y+13,0xff38799b);
        g.fill(thumb-2,y+13,thumb+2,y+15,handle);
        String label=I18n.get("webdisplays.gui.screencfg.volume")+" "+value+"%";
        g.drawCenteredString(font,label,x+width/2,y+4,0xffffffff);
    }
}
