/*
 * Copyright (C) 2018 BARBOTIN Nicolas
 */

package net.montoyo.wd.client.renderers;

import com.cinemamod.mcef.MCEFBrowser;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.world.phys.AABB;
import net.montoyo.wd.WebDisplays;
import net.montoyo.wd.entity.ScreenBlockEntity;
import net.montoyo.wd.entity.ScreenData;
import net.montoyo.wd.utilities.math.Vector3f;
import net.montoyo.wd.utilities.math.Vector3i;
import net.montoyo.wd.utilities.browser.WDClientBrowser;
import org.joml.Matrix4f;
import org.jetbrains.annotations.NotNull;

import static com.mojang.math.Axis.*;

public class ScreenRenderer implements BlockEntityRenderer<ScreenBlockEntity> {
	public ScreenRenderer() {
	}
	
	public static class ScreenRendererProvider implements BlockEntityRendererProvider<ScreenBlockEntity> {
		@Override
		public @NotNull BlockEntityRenderer<ScreenBlockEntity> create(@NotNull Context arg) {
			return new ScreenRenderer();
		}
	}
	
	// Use the same UV rectangle, rotation and pose as the browser quad.
	// The marker is a render overlay, never part of page content or hit testing.
	private static void drawLaser(Matrix4f matrix, ScreenData face, WDClientBrowser view, float sw, float sh) {
		int width = face.rotation.isVertical ? face.resolution.y : face.resolution.x;
		int height = face.rotation.isVertical ? face.resolution.x : face.resolution.y;
		if (width <= 0 || height <= 0 || view.laserX() >= width || view.laserY() >= height) return;
		float x = sw * ((view.laserX() + 0.5f) * 2 / width - 1);
		float y = sh * (1 - (view.laserY() + 0.5f) * 2 / height);
		float radius = Math.clamp(Math.min(sw, sh) * 0.019f, 0.017f, 0.055f);
		RenderSystem.setShader(GameRenderer::getPositionColorShader);
		BufferBuilder marker = Tesselator.getInstance().begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION_COLOR);
		// Three opaque discs keep the spot readable on both light and dark backgrounds.
		spot(marker, matrix, x, y, 0.506f, radius, 0xFF47111D);
		spot(marker, matrix, x, y, 0.5062f, radius * 0.80f, 0xFFFF263D);
		spot(marker, matrix, x, y, 0.5064f, radius * 0.37f, 0xFFFFF6EA);
		BufferUploader.drawWithShader(marker.buildOrThrow());
	}

	private static void spot(BufferBuilder builder, Matrix4f matrix, float x, float y, float z, float r, int color) {
		float dx = r, dy = 0;
		for (int i = 1; i <= 20; ++i) {
			float angle = i * (net.minecraft.util.Mth.TWO_PI / 20);
			float nx = net.minecraft.util.Mth.cos(angle) * r, ny = net.minecraft.util.Mth.sin(angle) * r;
			builder.addVertex(matrix, x, y, z).setColor(color);
			builder.addVertex(matrix, x + dx, y + dy, z).setColor(color);
			builder.addVertex(matrix, x + nx, y + ny, z).setColor(color);
			dx = nx; dy = ny;
		}
	}

	private final Vector3f mid = new Vector3f();
	private final Vector3i tmpi = new Vector3i();
	private final Vector3f tmpf = new Vector3f();
	
    // A large display can remain in view after its anchor's entire section
    // has left the camera frustum. NeoForge also culls global block entities
    // against getRenderBoundingBox before calling shouldRender.
    @Override
    public boolean shouldRenderOffScreen(ScreenBlockEntity te) {
        return true;
    }

    @Override
    public @NotNull AABB getRenderBoundingBox(ScreenBlockEntity te) {
        // The browser and laser sit 0.005 to 0.0064 blocks above the face.
        return te.getRenderBoundingBox().inflate(0.01);
    }

    // Override the vanilla 64-block check against the anchor corner. The
    // lifecycle already uses the transformed centre of each individual face.
    @Override
    public boolean shouldRender(ScreenBlockEntity te, net.minecraft.world.phys.Vec3 camera) {
        if (!te.isLoaded()) return false;
        for (int i = 0; i < te.screenCount(); i++)
            if (te.getScreen(i).inViewRange) return true;
        return false;
    }

	@Override
	public void render(ScreenBlockEntity te, float partialTick, @NotNull PoseStack poseStack, @NotNull MultiBufferSource bufferSource, int packedLight, int packedOverlay) {
		if (!te.isLoaded())
			return;

		//Disable lighting
//		RenderSystem.enableTexture();
//      RenderSystem.disableCull();
		RenderSystem.disableBlend();
		
		for (int i = 0; i < te.screenCount(); i++) {
			ScreenData scr = te.getScreen(i);
            if (!scr.inViewRange) continue;
			if (scr.browser == null) {
				scr.createBrowser(te, true);
				// Always skip this frame if browser was null - wait for it to initialize
				continue;
			}

			// Check if browser renderer and texture are ready
			if (!(scr.browser instanceof MCEFBrowser)) {
				continue;
			}
			MCEFBrowser mcefBrowser = (MCEFBrowser) scr.browser;
			if (mcefBrowser.getRenderer() == null || mcefBrowser.getRenderer().getTextureID() == 0) {
				continue;
			}
			
			// TODO: manually backface cull the screens
			
			tmpi.set(scr.side.right);
			tmpi.mul(scr.size.x);
			tmpi.addMul(scr.side.up, scr.size.y);
			tmpf.set(tmpi);
			mid.set(0.5, 0.5, 0.5);
			mid.addMul(tmpf, 0.5f);
			tmpf.set(scr.side.left);
			mid.addMul(tmpf, 0.5f);
			tmpf.set(scr.side.down);
			mid.addMul(tmpf, 0.5f);
			
			poseStack.pushPose();
			poseStack.translate(mid.x, mid.y, mid.z);
			
			switch (scr.side) {
				case BOTTOM:
					poseStack.mulPose(XP.rotationDegrees(90.0f));
					break;
				
				case TOP:
					poseStack.mulPose(XN.rotationDegrees(90.0f));
					break;
				
				case NORTH:
					poseStack.mulPose(YN.rotationDegrees(180.f));
					break;
				
				case SOUTH:
					break;
				
				case WEST:
					poseStack.mulPose(YN.rotationDegrees(90.f));
					break;
				
				case EAST:
					poseStack.mulPose(YP.rotationDegrees(90.f));
					break;
			}
			
			if (scr.doTurnOnAnim) {
				long lt = System.currentTimeMillis() - scr.turnOnTime;
				float ft = ((float) lt) / 100.0f;
				
				if (ft >= 1.0f) {
					ft = 1.0f;
					scr.doTurnOnAnim = false;
				}
				
				poseStack.scale(ft, ft, 1.0f);
			}
			
			if (!scr.rotation.isNull)
				poseStack.mulPose(ZP.rotationDegrees(scr.rotation.angle));
			
			float sw = ((float) scr.size.x) * 0.5f - 2.f / 16.f;
			float sh = ((float) scr.size.y) * 0.5f - 2.f / 16.f;
			
			if (scr.rotation.isVertical) {
				float tmp = sw;
				sw = sh;
				sh = tmp;
			}
			
			Tesselator tesselator = Tesselator.getInstance();
			//TODO: don't use tesselator
			RenderSystem.enableDepthTest();
			RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
			RenderSystem.setShaderTexture(0, mcefBrowser.getRenderer().getTextureID());
			RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
			BufferBuilder builder = tesselator.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
			builder.addVertex(poseStack.last().pose(), -sw, -sh, 0.505f).setUv(0.f, 1.f).setColor(1.f, 1.f, 1.f, 1.f);
			builder.addVertex(poseStack.last().pose(), sw, -sh, 0.505f).setUv(1.f, 1.f).setColor(1.f, 1.f, 1.f, 1.f);
			builder.addVertex(poseStack.last().pose(), sw, sh, 0.505f).setUv(1.f, 0.f).setColor(1.f, 1.f, 1.f, 1.f);
			builder.addVertex(poseStack.last().pose(), -sw, sh, 0.505f).setUv(0.f, 0.f).setColor(1.f, 1.f, 1.f, 1.f);
			BufferUploader.drawWithShader(builder.buildOrThrow());//Minecraft does shit with mah texture otherwise...
			if (mcefBrowser instanceof WDClientBrowser browser && browser.laserVisible())
				drawLaser(poseStack.last().pose(), scr, browser, sw, sh);
			RenderSystem.disableDepthTest();
			poseStack.popPose();
		}


//        //Bounding box debugging
//        poseStack.pushPose();
//        poseStack.translate(-te.getBlockPos().getX(), -te.getBlockPos().getY(), -te.getBlockPos().getZ());
//        LevelRenderer.renderLineBox(
//                poseStack, bufferSource.getBuffer(RenderType.LINES),
//                te.getRenderBoundingBox(), 1, 1, 1, 1f
//        );
//        poseStack.popPose();
		
		//Re-enable lighting
//        RenderSystem.enableCull();
	}
}
