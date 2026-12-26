package net.montoyo.wd.gal;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.montoyo.wd.client.renderers.KeyboardClock;
import net.montoyo.wd.registry.ItemRegistry;
import net.montoyo.wd.registry.TileRegistry;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.event.RenderHandEvent;
import net.neoforged.neoforge.client.extensions.common.IClientItemExtensions;
import net.neoforged.neoforge.client.extensions.common.RegisterClientExtensionsEvent;

/** A single baked mechanical keyboard shared by both items, with a live display. */
@EventBusSubscriber(modid = "webdisplays", value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class RemoteModel {
    private static final ModelResourceLocation BODY = ModelResourceLocation.standalone(
            ResourceLocation.fromNamespaceAndPath("webdisplays", "item/keyboard_body"));

    @SubscribeEvent public static void register(ModelEvent.RegisterAdditional event) {
        event.register(BODY);
    }

    @SubscribeEvent public static void renderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(TileRegistry.KEYBOARD.get(), context -> new KeyboardClock());
    }

    @SubscribeEvent public static void items(RegisterClientExtensionsEvent event) {
        event.registerItem(new IClientItemExtensions() {
            private KeyboardItemRenderer renderer;
            @Override public BlockEntityWithoutLevelRenderer getCustomRenderer() {
                if (renderer == null) renderer = new KeyboardItemRenderer(Minecraft.getInstance());
                return renderer;
            }
        }, ItemRegistry.KEYBOARD.get(), ItemRegistry.GAL_REMOTE.get());
    }

    private static final class KeyboardItemRenderer extends BlockEntityWithoutLevelRenderer {
        private KeyboardItemRenderer(Minecraft mc) {
            super(mc.getBlockEntityRenderDispatcher(), mc.getEntityModels());
        }

        @Override public void renderByItem(ItemStack stack, ItemDisplayContext context, PoseStack pose,
                                            MultiBufferSource buffers, int light, int overlay) {
            Minecraft mc = Minecraft.getInstance();
            var body = mc.getModelManager().getModel(BODY);
            var out = ItemRenderer.getFoilBufferDirect(buffers, Sheets.cutoutBlockSheet(), true, stack.hasFoil());
            mc.getItemRenderer().renderModelLists(body, stack, light, overlay, pose, out);
            pose.pushPose();
            pose.translate(0, 15 / 32f, 6.5F / 32f);
            pose.scale(1 / 32f, 1 / 32f, 1 / 32f);
            KeyboardClock.display(mc.level, pose, buffers, stack.is(ItemRegistry.GAL_REMOTE.get()));
            pose.popPose();
        }
    }

    // Sample the input lock once per client tick, never once per render pass.
    // Reversing direction reuses the same position, even during a partial lift.
    private static final int LIFT_TICKS = 6;
    private static int previousLift, lift;

    static void tick() {
        previousLift = lift;
        lift = Mth.clamp(lift + (RemoteInput.active() ? 1 : -1), 0, LIFT_TICKS);
    }

    static void reset() {
        previousLift = lift = 0;
    }

    private static float raised(float partialTick) {
        float t = Mth.lerp(Mth.clamp(partialTick, 0f, 1f), (float) previousLift, lift) / LIFT_TICKS;
        return t * t * (3 - 2 * t);
    }

    /** Carry at the main-hand side. Lift and level the board only after a successful grab. */
    public static boolean renderInFront(RenderHandEvent event) {
        if (event.getHand() != InteractionHand.MAIN_HAND || !event.getItemStack().is(ItemRegistry.GAL_REMOTE.get()))
            return false;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return false;
        PoseStack pose = event.getPoseStack();
        var projection = RenderSystem.getProjectionMatrix();
        float halfHeight = 1f / Math.max(.6f, Math.abs(projection.m11()));
        float halfWidth = 1f / Math.max(.35f, Math.abs(projection.m00()));
        float up = raised(event.getPartialTick());
        float carry = 1f - up;
        float side = mc.player.getMainArm() == HumanoidArm.RIGHT ? 1f : -1f;
        float size = Math.min(Mth.lerp(up, .83f, 1.33f) * halfHeight,
                              Mth.lerp(up, .62f, 1.20f) * halfWidth);

        // A shallow arc clears the hotbar. Fade out swing while typing, but keep equip motion.
        float swing = carry * Mth.sin(Mth.sqrt(event.getSwingProgress()) * Mth.PI);
        float x = .70f * halfWidth * carry - .32f * halfHeight * swing;
        float y = -.50f - .30f * carry + .20f * up * carry - .86f * event.getEquipProgress();
        pose.pushPose();
        pose.translate(side * x, halfHeight * (y + .09f * swing), -1f - .14f * swing);
        pose.mulPose(Axis.ZP.rotationDegrees(-side * (8f * carry + 12f * swing)));
        pose.mulPose(Axis.YP.rotationDegrees(-side * 17f * carry));
        pose.mulPose(Axis.XP.rotationDegrees(27f - 12f * carry - 48f * swing));
        pose.scale(size, size, size);
        mc.getItemRenderer().renderStatic(event.getItemStack(), ItemDisplayContext.NONE,
                event.getPackedLight(), OverlayTexture.NO_OVERLAY, pose,
                event.getMultiBufferSource(), mc.level, 0);
        pose.popPose();
        return true;
    }
}
