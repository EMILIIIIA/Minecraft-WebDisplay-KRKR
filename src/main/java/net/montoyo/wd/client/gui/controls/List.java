/*
 * Copyright (C) 2018 BARBOTIN Nicolas
 */

package net.montoyo.wd.client.gui.controls;

import net.minecraft.client.gui.GuiGraphics;
import net.montoyo.wd.client.gui.loading.JsonOWrapper;
import java.util.ArrayList;

public class List extends BasicControl {

    private static class Entry {
        public final String text;
        public final Object userdata;

        public Entry(String t, Object o) {
            text = t;
            userdata = o;
        }

    }

    public static class EntryClick extends Event<List> {

        private final int id;
        private final Entry entry;

        public EntryClick(List lst) {
            source = lst;
            id = lst.selected;
            entry = lst.content.get(lst.selected);
        }

        public int getId() {
            return id;
        }

        public String getLabel() {
            return entry.text;
        }

        public Object getUserdata() {
            return entry.userdata;
        }

    }

    private int width;
    private int height;
    private final ArrayList<Entry> content = new ArrayList<>();
    private String emptyLabel = "";
    private int selected = -1;
    private int selColor = 0xFF0080FF;

    //Scroll handling
    private int contentH = 0;
    private int scrollSize;
    private double scrollPos = 0;
    private boolean scrolling = false;
    private double scrollGrab;

    public List() {
    }

    public List(int x, int y, int w, int h) {
        this.x = x;
        this.y = y;
        width = w;
        height = h;
        scrollSize = h - 2;
        updateContent();
    }

    private int getYOffset() {
        if (height - 2 <= scrollSize) return 0;
        double amount = ((double) scrollPos) / ((double) (height - 2 - scrollSize)) * ((double) (contentH - height));
        return (int) amount;
    }

    private boolean isInScrollbar(double mouseX, double mouseY) {
        return scrollSize < height - 2 && mouseX >= x + width - 5 && mouseX <= x + width - 1 && mouseY >= y + 1 + scrollPos && mouseY <= y + 1 + scrollPos + scrollSize;
    }

    public void setSize(int w, int h) {
        width = w;
        height = h;
        updateContent();
    }

    public void setWidth(int width) {
        this.width = width;
        updateContent();
    }

    public void setHeight(int height) {
        this.height = height;
        updateContent();
    }

    @Override
    public int getWidth() {
        return width;
    }

    @Override
    public int getHeight() {
        return height;
    }

    public void updateContent() {
        contentH = content.size() * 12 + 4;

        int h2 = height - 2;
        if(contentH <= h2) {
            scrollSize = h2;
            scrollPos = 0;
        } else {
            scrollSize = h2 * h2 / contentH;

            if(scrollSize < 4)
                scrollSize = 4;
            scrollPos = Math.min(scrollPos, h2 - scrollSize);
        }

    }

    public int addElement(String str) {
        return addElement(str, null);
    }

    public int addElement(String str, Object ud) {
        content.add(new Entry(str, ud));
        updateContent();
        return content.size() - 1;
    }

    public int addElementRaw(String str) {
        return addElement(str, null);
    }

    public int addElementRaw(String str, Object ud) {
        content.add(new Entry(str, ud));
        return content.size() - 1;
    }

    @Override
    public void setDisabled(boolean dis) {
        disabled = dis;

        if(dis) {
            selected = -1;
        }
    }

    @Override
    public void disable() {
        disabled = true;
        selected = -1;
    }

    @Override
    public boolean mouseMove(double mouseX, double mouseY) {
        int sel = -1;
        if(!disabled && mouseX >= x + 1 && mouseX <= x + width - 6 && mouseY >= y + 4 && mouseY <= y + height - 2) {
            int offset = y + 4 - getYOffset();
            sel = (int) ((mouseY - offset) / 12);

            if(sel < 0 || sel >= content.size())
                sel = -1;
        }

        if(selected != sel) {
            selected = sel;

            return true;
        }

        return false;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int mouseButton) {
        if(!disabled && mouseButton == 0) {
            // Use the click coordinates even if another control consumed the last mouse move.
            mouseMove(mouseX, mouseY);
            if(isInScrollbar(mouseX, mouseY)) {
                scrolling = true;
                scrollGrab = mouseY - (y + 1 + scrollPos);
                return true;
            } else if(selected >= 0) {
                parent.actionPerformed(new EntryClick(this));
                return true;
            }

            return false;
        }

        return false;
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int state) {
        if(!disabled && scrolling) {
            scrolling = false;
            return true;
        }

        return false;
    }

    @Override
    public boolean mouseScroll(double mouseX, double mouseY, double amount) {
        if(!disabled && !scrolling && scrollSize < height - 2 && mouseX >= x && mouseX <= x + width && mouseY >= y && mouseY <= y + height) {
            double disp = 12.d * ((double) (height - 2 - scrollSize)) / ((double) (contentH - height));
            double sp = scrollPos;

            if(amount < 0)
                sp += (int) disp;
            else
                sp -= (int) disp;

            if(sp < 0)
                sp = 0;
            else if(sp > height - 2 - scrollSize)
                sp = height - 2 - scrollSize;

            if(sp != scrollPos) {
                scrollPos = sp;
            }

            return true;
        }

        return false;
    }

    @Override
    public boolean mouseClickMove(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if(!disabled && scrolling) {
            double sp = mouseY - scrollGrab - y - 1;
            if(sp < 0)
                sp = 0;
            else if(sp > height - 2 - scrollSize)
                sp = height - 2 - scrollSize;

            if(scrollPos != sp) {
                scrollPos = sp;
            }

            return true;
        }

        return false;
    }

    @Override
    public void draw(GuiGraphics graphics, int mouseX, int mouseY, float ptt) {
        if (!visible) return;
        graphics.fill(x, y, x + width, y + height, 0x88000000);
        graphics.renderOutline(x, y, width, height, 0xFF616D79);
        graphics.enableScissor(x + 1, y + 1, x + width - 1, y + height - 1);
        try {
            int scroll = getYOffset();
            if (content.isEmpty())
                graphics.drawCenteredString(font, emptyLabel, x + width / 2, y + 8, 0xFF9BA9B7);
            for (int i = scroll / 12; i < content.size(); i++) {
                int top = 4 + i * 12 - scroll;
                if (top >= height - 1) break;
                int color = i == selected ? selColor : COLOR_WHITE;
                graphics.drawString(font, content.get(i).text, x + 4, y + top, color, false);
            }
            if (scrollSize < height - 2) {
                int top = y + 1 + (int) scrollPos;
                graphics.fill(x + width - 5, top, x + width - 1, top + scrollSize,
                        scrolling || isInScrollbar(mouseX, mouseY) ? 0xFFCDDBE9 : 0xFF8193A8);
            }
        } finally {
            graphics.disableScissor();
        }
    }

    public String getEntryLabel(int id) {
        return content.get(id).text;
    }

    public Object getEntryUserdata(int id) {
        return content.get(id).userdata;
    }

    public int findEntryByLabel(String label) {
        for(int i = 0; i < content.size(); i++) {
            if(content.get(i).text.equals(label))
                return i;
        }

        return -1;
    }

    public int findEntryByUserdata(Object o) {
        if(o == null) {
            for(int i = 0; i < content.size(); i++) {
                if(content.get(i).userdata == null)
                    return i;
            }
        } else {
            for(int i = 0; i < content.size(); i++) {
                if(content.get(i).userdata != null && content.get(i).userdata.equals(o))
                    return i;
            }
        }

        return -1;
    }

    public void setSelectionColor(int selColor) {
        this.selColor = selColor;
    }

    public int getSelectionColor() {
        return selColor;
    }

    public int getElementCount() {
        return content.size();
    }

    public void removeElement(int id) {
        if(selected != -1 && id == content.size() - 1)
                selected = -1;

        content.remove(id);
        updateContent();
    }

    public void removeElementRaw(int id) {
        if(selected != -1 && id == content.size() - 1)
            selected = -1;

        content.remove(id);
    }

    public void clear() {
        content.clear();
        scrollPos = 0;
        scrolling = false;
        scrollSize = height - 2;
        selected = -1;
    }

    public void clearRaw() {
        content.clear();
        scrollPos = 0;
        scrolling = false;
        selected = -1;
    }

    @Override
    public void load(JsonOWrapper json) {
        super.load(json);
        width = json.getInt("width", 100);
        height = json.getInt("height", 100);
        selColor = json.getColor("selectionColor", 0xFF0080FF);
        emptyLabel = tr(json.getString("emptyLabel", ""));
        updateContent();
    }

}
