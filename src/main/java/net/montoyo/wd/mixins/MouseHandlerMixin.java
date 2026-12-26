package net.montoyo.wd.mixins;

import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.montoyo.wd.client.LaserPointerInput;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MouseHandler.class)
public class MouseHandlerMixin {
    @Shadow
    @Final
    private Minecraft minecraft;

    @Inject(at = @At("HEAD"), method = "onPress", cancellable = true)
    public void prePress(long p_91531_, int p_91532_, int p_91533_, int p_91534_, CallbackInfo ci) {
        if (p_91531_ == minecraft.getWindow().getWindow() && LaserPointerInput.handleButton(minecraft, p_91532_, p_91533_)) ci.cancel();
    }
}
