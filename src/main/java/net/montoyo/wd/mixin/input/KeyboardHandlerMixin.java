package net.montoyo.wd.mixin.input;

import net.minecraft.client.KeyboardHandler;
import net.montoyo.wd.gal.RemoteInput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** NeoForge's post-key event runs after vanilla has already handled Esc, F3 and hotkeys. */
@Mixin(KeyboardHandler.class)
abstract class KeyboardHandlerMixin {
    @Inject(method = "keyPress(JIIII)V", at = @At("HEAD"), cancellable = true)
    private void wd$key(long window, int key, int scan, int action, int mods, CallbackInfo ci) {
        if (RemoteInput.key(window, key, scan, action, mods)) ci.cancel();
    }

    @Inject(method = "charTyped(JII)V", at = @At("HEAD"), cancellable = true)
    private void wd$character(long window, int codePoint, int mods, CallbackInfo ci) {
        if (RemoteInput.character(window, codePoint, mods)) ci.cancel();
    }
}
