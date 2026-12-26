// SPDX-License-Identifier: LGPL-2.1-or-later
// Modified for the WebDisplay-KRKR MCEF library, 2026-12-26. See mcef/CHANGES.md.
/*
 *     MCEF (Minecraft Chromium Embedded Framework)
 *     Copyright (C) 2023 CinemaMod Group
 *
 *     This library is free software; you can redistribute it and/or
 *     modify it under the terms of the GNU Lesser General Public
 *     License as published by the Free Software Foundation; either
 *     version 2.1 of the License, or (at your option) any later version.
 *
 *     This library is distributed in the hope that it will be useful,
 *     but WITHOUT ANY WARRANTY; without even the implied warranty of
 *     MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 *     Lesser General Public License for more details.
 *
 *     You should have received a copy of the GNU Lesser General Public
 *     License along with this library; if not, write to the Free Software
 *     Foundation, Inc., 51 Franklin Street, Fifth Floor, Boston, MA  02110-1301
 *     USA
 */

// Modified by KrkrCraft on 2026-12-26 for NeoForge 1.21.1.
package com.cinemamod.mcef.internal;

import com.cinemamod.mcef.MCEF;
import com.cinemamod.mcef.MCEFDownloader;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.io.IOException;

public class MCEFDownloaderMenu extends Screen {
    private static final MCEFDownloadListener status = MCEFDownloadListener.INSTANCE;
    private final Screen menu;
    private final MCEFDownloader.ManualDownload manual = MCEFDownloader.manualDownload();
    private Button retry, skip, local, copy;
    private int top, span, feedbackTicks;
    private Component feedback;
    private RuntimeBootstrap.Prompt last;

    public MCEFDownloaderMenu(Screen menu) {
        super(Component.literal("MCEF · Chromium " + MCEFDownloader.CHROMIUM));
        this.menu = menu;
    }

    private Button button(String key, int x, int y, int w, Button.OnPress action) {
        return addRenderableWidget(Button.builder(Component.translatable(key), action)
                .bounds(x, y, w, 20).build());
    }

    @Override protected void init() {
        span = Math.min(width - 20, 394);
        top = Math.max(3, (height - (manual == null ? 82 : 184)) / 2);
        int row = top + 61;
        retry = button("mcef.startup.retry", 0, row, 120, b -> {
            b.active = false;
            RuntimeBootstrap.start(true);
        });
        skip = button("mcef.startup.skip", 0, row, 120, b -> RuntimeBootstrap.skip());
        if (manual != null) {
            int left = (width - span) / 2, third = (span - 8) / 3;
            local = button("mcef.manual.recheck", left, row, third, b -> {
                b.active = false;
                // Respect skip-download even if the local file is invalid.
                RuntimeBootstrap.start(false);
            });
            int bottom = top + 162;
            button("mcef.manual.open", left, bottom, third,
                    b -> Util.getPlatform().openUri(manual.release()))
                    .setTooltip(Tooltip.create(Component.literal(manual.release().toString())));
            copy = button("mcef.manual.copy", left + third + 4, bottom, third, b -> {
                minecraft.keyboardHandler.setClipboard(manual.direct().toASCIIString());
                feedback("mcef.manual.copied");
            });
            copy.setTooltip(Tooltip.create(Component.literal(manual.sourceName())));
            button("mcef.manual.folder", left + 2 * (third + 4), bottom, third, b -> {
                try {
                    Util.getPlatform().openFile(manual.prepareFolder().toFile());
                } catch (IOException | RuntimeException ex) {
                    MCEF.getLogger().warn("Cannot open MCEF recovery directory", ex);
                    feedback("mcef.manual.folder_error");
                }
            }).setTooltip(Tooltip.create(Component.literal(manual.target().getParent().toString())));
        }
        update(RuntimeBootstrap.prompt());
    }

    private void feedback(String key) {
        feedback = Component.translatable(key);
        feedbackTicks = 65;
    }

    private void update(RuntimeBootstrap.Prompt prompt) {
        last = prompt;
        boolean offline = prompt == RuntimeBootstrap.Prompt.OFFLINE;
        boolean three = local != null && offline;
        if (local != null) local.visible = local.active = three;
        retry.visible = skip.visible = retry.active = skip.active = prompt != RuntimeBootstrap.Prompt.NONE;
        retry.setMessage(Component.translatable(offline ? "mcef.startup.once" : "mcef.startup.retry"));
        int w = three ? (span - 8) / 3 : (span - 4) / 2;
        retry.setWidth(w);
        skip.setWidth(w);
        retry.setX((width - span) / 2 + (three ? w + 4 : 0));
        skip.setX(retry.getX() + w + 4);
    }

    private void line(GuiGraphics gui, Component text, int y, int color) {
        float scale = Math.min(1f, (width - 16f) / Math.max(1, font.width(text)));
        gui.pose().pushPose();
        gui.pose().translate(width / 2, y, 0);
        gui.pose().scale(scale, scale, 1f);
        gui.drawCenteredString(font, text, 0, 0, color);
        gui.pose().popPose();
    }

    @Override public void render(GuiGraphics g, int mouseX, int mouseY, float tick) {
        var prompt = RuntimeBootstrap.prompt();
        if (prompt != last) update(prompt);
        super.render(g, mouseX, mouseY, tick);
        int cx = width / 2;
        line(g, title, top, 0xFFCD64);
        if (prompt != RuntimeBootstrap.Prompt.NONE) {
            var message = Component.translatable(prompt == RuntimeBootstrap.Prompt.OFFLINE
                    ? "mcef.startup.offline" : "mcef.startup.error");
            int y = top + 17;
            for (var part : font.split(message, span)) {
                g.drawCenteredString(font, part, cx, y, 0xFFFFFF);
                y += font.lineHeight + 2;
            }
        } else {
            float p = Math.clamp(status.getProgress(), 0, 1);
            line(g, Component.literal(status.getTask()), top + 22, 0xFFFFFF);
            g.fill(cx - span / 2, top + 39, cx + span / 2, top + 45, 0xFF383E45);
            g.fill(cx - span / 2, top + 39, cx - span / 2 + Math.round(span * p), top + 45, 0xFF64CEA0);
            g.drawCenteredString(font, Math.round(p * 100) + "%", cx, top + 55, 0xFFFFFF);
        }
        if (manual == null) return;
        g.fill(cx - span / 2, top + 88, cx + span / 2, top + 89, 0x6693A3B5);
        String tag = manual.release().getPath().substring(manual.release().getPath().lastIndexOf('/') + 1);
        line(g, Component.translatable("mcef.manual.title", tag), top + 95, 0xFFCD64);
        line(g, Component.translatable("mcef.manual.pick"), top + 109, 0xFFFFFF);
        line(g, Component.translatable("mcef.manual.place"), top + 121, 0xFFFFFF);
        line(g, Component.literal("config/mcef/" + manual.target().getParent().getFileName() + "/"), top + 133, 0x83E6D6);
        String action = switch (prompt) {
            case OFFLINE -> "mcef.manual.local";
            case RETRY -> "mcef.manual.retry";
            case NONE -> "mcef.manual.restart";
        };
        line(g, feedbackTicks > 0 ? feedback : Component.translatable(action), top + 147, 0xD4DDE9);
    }

    @Override public void tick() {
        if (feedbackTicks > 0) feedbackTicks--;
        if (status.isDone() || status.isFailed()) minecraft.setScreen(menu);
    }
    @Override public boolean shouldCloseOnEsc() { return false; }
    @Override public boolean isPauseScreen() { return true; }
}
