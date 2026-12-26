package net.montoyo.wd.config;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.config.ModConfig;
import net.montoyo.wd.WebDisplays;
import net.montoyo.wd.config.annoconfg.AnnoCFG;
import net.montoyo.wd.config.annoconfg.annotation.format.*;
import net.montoyo.wd.config.annoconfg.annotation.value.Default;
import net.montoyo.wd.config.annoconfg.annotation.value.DoubleRange;
import net.montoyo.wd.config.annoconfg.annotation.value.IntRange;

@Config(type = ModConfig.Type.CLIENT)
public class ClientConfig {
	@SuppressWarnings("unused")
	private static AnnoCFG CFG;

	public static void init(IEventBus bus) {
		CFG = new AnnoCFG(bus, ClientConfig.class);
	}

	@Name("load_distance")
	@Comment("Base screen loading distance in blocks (minimum 42). Each extra block on the longer edge adds 2.")
	@Translation("config.webdisplays.load_distance")
	@DoubleRange(minV = 42, maxV = Double.MAX_VALUE)
	@Default(valueD = 42)
	public static double loadDistance = 42.0;

	@Name("unload_distance")
	@Comment("Base unloading distance in blocks. Uses the same size bonus and stays at least 2 above loading.")
	@Translation("config.webdisplays.unload_distance")
	@DoubleRange(minV = 44, maxV = Double.MAX_VALUE)
	@Default(valueD = 44)
	public static double unloadDistance = 44.0;

	@Name("pad_resolution")
	@Comment({
			"The resolution that minePads should use",
			"Smaller values produce lower qualities, higher values produce higher qualities",
			"Due to how web browsers work however, the larger this value is, the smaller text is",
			"Also, higher values will invariably lag more",
			"A good goto value for this would be the height of your monitor, in pixels",
			"A standard monitor is (at least currently) 1080",
	})
	@Translation("config.webdisplays.pad_res")
	@IntRange(minV = 0, maxV = Integer.MAX_VALUE)
	@Default(valueI = 720)
	public static int padResolution = 720;

	@Name("side_pad")
	@Comment({
			"When this is true, the minePad is placed off to the side of the screen when held, so it's visible but doesn't take up too much of the screen",
			"When this is false, the minePad is placed closer to the center of the screen, allow it to be seen better, but taking up more of your view",
	})
	@Translation("config.webdisplays.side_pad")
	@Default(valueBoolean = true)
	public static boolean sidePad = true;

	@Comment({
			"Options relating to input handling"
	})
	@CFGSegment("input")
	public static class Input {
		@Name("keyboard_camera")
		@Comment({
				"Center the view on the whole screen while using a keyboard. Clicks never change the target.",
				"Disable to keep the normal player view.",
		})
		@Translation("config.webdisplays.keyboard_camera")
		@Default(valueBoolean = true)
		public static boolean keyboardCamera = true;

		@Name("switch_buttons")
		@Comment("Swap laser buttons. By default left click is primary and right click is secondary.")
		@Translation("config.webdisplays.switch_buttons")
		@Default(valueBoolean = false)
		public static boolean switchButtons = false;
	}

	@SuppressWarnings("unused")
	public static void postLoad() {
		loadDistance = Math.max(net.montoyo.wd.entity.ScreenRange.BASE, loadDistance);
		if (unloadDistance < loadDistance + 2.0)
			unloadDistance = loadDistance + 2.0;

		// cache pad resolution
		WebDisplays.INSTANCE.padResY = padResolution;
		WebDisplays.INSTANCE.padResX = WebDisplays.INSTANCE.padResY * WebDisplays.PAD_RATIO;

		// cache unload/load distances
		WebDisplays.INSTANCE.unloadDistance2 = unloadDistance * unloadDistance;
		WebDisplays.INSTANCE.loadDistance2 = loadDistance * loadDistance;
	}
}
