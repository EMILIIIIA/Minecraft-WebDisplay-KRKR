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

// Modified by KrkrCraft on 2026-12-25 for JCEF 158 and NeoForge 1.21.1.
package com.cinemamod.mcef.mixins;

import com.cinemamod.mcef.internal.RuntimeBootstrap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.ClientPackSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.nio.file.Path;

@Mixin(ClientPackSource.class)
public class CefDownloadMixin {
    @Inject(at = @At("HEAD"), method = "<clinit>")
    private static void sinit(CallbackInfo callbackInfo) {
        // Use the instance's game directory even when a launcher sets a different working directory.
        var game = Minecraft.getInstance().gameDirectory.toPath();
        Path libs = game.resolve("mods").resolve("mcef-libraries");
        System.setProperty("mcef.libraries.path",
                Path.of(System.getProperty("mcef.libraries.path", libs.toString())).toAbsolutePath().normalize().toString());
        System.setProperty("mcef.archives.path",
                game.resolve("config").resolve("mcef").toAbsolutePath().normalize().toString());
        RuntimeBootstrap.start(false);
    }
}
