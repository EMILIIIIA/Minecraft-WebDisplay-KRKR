package krkrcraft.test.background;

import com.mojang.blaze3d.platform.InputConstants;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(InputConstants.class)
abstract class NoPointerMixin {
    // No cursor capture or cursor repositioning in an automated test process.
    @Inject(method="grabOrReleaseMouse", at=@At("HEAD"), cancellable=true)
    private static void wdtest$keepDesktopPointer(CallbackInfo ci) {
        ci.cancel();
    }
}
