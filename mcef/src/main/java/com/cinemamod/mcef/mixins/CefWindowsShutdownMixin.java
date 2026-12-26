// SPDX-License-Identifier: LGPL-2.1-or-later
// Modified for the WebDisplay-KRKR MCEF library, 2026-12-26. See mcef/CHANGES.md.
// Modified by KrkrCraft on 2026-12-25 for JCEF 158 and NeoForge 1.21.1.
package com.cinemamod.mcef.mixins;

import com.cinemamod.mcef.MCEF;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
public class CefWindowsShutdownMixin {
    // Close only our own instance, before Minecraft destroys the render context.
    @Inject(at = @At("HEAD"), method = "close")
    private void mcefShutdown(CallbackInfo ci) {
        MCEF.shutdown();
    }
}
