package krkrcraft.test.background;

import com.mojang.blaze3d.platform.Window;
import java.util.function.IntSupplier;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import net.neoforged.fml.loading.ImmediateWindowHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import static org.lwjgl.glfw.GLFW.*;

@Mixin(Window.class)
abstract class BackgroundWindowMixin {
    // Apply hints before the native window exists. A hide in the first tick is too late.
    @Redirect(method="<init>", at=@At(value="INVOKE", remap=false,
            target="Lnet/neoforged/fml/loading/ImmediateWindowHandler;setupMinecraftWindow(Ljava/util/function/IntSupplier;Ljava/util/function/IntSupplier;Ljava/util/function/Supplier;Ljava/util/function/LongSupplier;)J"))
    private long wdtest$create(IntSupplier width, IntSupplier height, Supplier<String> title, LongSupplier monitor) {
        glfwWindowHint(GLFW_VISIBLE, GLFW_FALSE);
        glfwWindowHint(GLFW_FOCUSED, GLFW_FALSE);
        glfwWindowHint(GLFW_FOCUS_ON_SHOW, GLFW_FALSE);
        long handle=ImmediateWindowHandler.setupMinecraftWindow(width, height, title, monitor);
        if(handle!=0L) {
            glfwSetWindowAttrib(handle, GLFW_FOCUS_ON_SHOW, GLFW_FALSE);
            glfwHideWindow(handle);
            if(glfwGetWindowAttrib(handle,GLFW_FOCUSED)!=GLFW_FALSE)
                throw new IllegalStateException("Test window unexpectedly focused at creation");
            System.out.println("WD_TEST background window created without focus");
        }
        return handle;
    }

    @Inject(method="<init>", at=@At("RETURN"))
    private void wdtest$background(CallbackInfo ci) {
        long window=((Window)(Object)this).getWindow();
        glfwSetWindowAttrib(window, GLFW_FOCUS_ON_SHOW, GLFW_FALSE);
        glfwHideWindow(window);
        System.out.println("WD_TEST background window initialized");
    }
}
