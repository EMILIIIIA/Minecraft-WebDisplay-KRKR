// Recovered for KrkrCraft from the installed WebDisplays REMASTER 2.1.0 (MIT).
package net.montoyo.wd.config;

import net.montoyo.wd.WebDisplays;
import net.montoyo.wd.config.annoconfg.AnnoCFG;
import net.montoyo.wd.config.annoconfg.annotation.format.CFGSegment;
import net.montoyo.wd.config.annoconfg.annotation.format.Comment;
import net.montoyo.wd.config.annoconfg.annotation.format.Config;
import net.montoyo.wd.config.annoconfg.annotation.format.Name;
import net.montoyo.wd.config.annoconfg.annotation.format.Translation;
import net.montoyo.wd.config.annoconfg.annotation.value.Default;
import net.montoyo.wd.config.annoconfg.annotation.value.DoubleRange;
import net.montoyo.wd.config.annoconfg.annotation.value.IntRange;
import net.montoyo.wd.config.annoconfg.annotation.value.LongRange;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.config.ModConfig.Type;

@Config(
    type = Type.COMMON
)
public class CommonConfig {
    private static AnnoCFG CFG;
    @Name("hard_recipes")
    @Comment({"If true, breaking the minePad is required to craft upgrades."})
    @Translation("config.webdisplays.hard_recipes")
    @Default(
        valueBoolean = true
    )
    public static boolean hardRecipes = true;
    @Name("join_message")
    @Comment({"Whether or not webdisplays should thank the user for using the mod"})
    @Translation("config.webdisplays.join_message")
    @Default(
        valueBoolean = true
    )
    public static boolean joinMessage = true;
    @Name("disable_ownership_thief")
    @Comment({"If true, the ownership thief item will be disabled"})
    @Translation("config.webdisplays.disable_thief")
    @Default(
        valueBoolean = false
    )
    public static boolean disableOwnershipThief = false;

    public static void init(IEventBus bus) {
        CFG = new AnnoCFG(bus, CommonConfig.class);
    }

    public static void postLoad() {
        WebDisplays.INSTANCE.miniservPort = CommonConfig.MiniServ.miniservPort;
        WebDisplays.INSTANCE.miniservQuota = CommonConfig.MiniServ.miniservQuota * 1024L;
    }

    @Comment({"Options for the browsers (both the minePad and the screens)"})
    @CFGSegment("browser_options")
    public static class Browser {
        @Name("blacklist")
        @Comment({"The page which screens should open up to when turning on"})
        @Translation("config.webdisplays.blacklist")
        @Default(
            valueStr = ""
        )
        public static String[] blacklist = new String[0];
        @Name("home_page")
        @Comment({"The page which screens should open up to when turning on"})
        @Translation("config.webdisplays.home_page")
        @Default(
            valueStr = "mod://webdisplays/main.html"
        )
        public static String homepage = "mod://webdisplays/main.html";
    }

    @Comment({"Options for the miniserver"})
    @CFGSegment("mini_server")
    public static class MiniServ {
        @Name("miniserv_port")
        @Comment({"The port used by miniserv. 0 to disable"})
        @Translation("config.webdisplays.miniserv_port")
        @IntRange(
            minV = 0,
            maxV = 32767
        )
        @Default(
            valueI = 25566
        )
        public static int miniservPort = 25566;
        @Name("miniserv_quota")
        @Comment({"The amount of data that can be uploaded to miniserv, in KiB (so 1024 = 1 MiO)"})
        @Translation("config.webdisplays.miniserv_quota")
        @LongRange(
            minV = 0L,
            maxV = Long.MAX_VALUE
        )
        @Default(
            valueL = 1920L
        )
        public static long miniservQuota = 1024L;
    }

    @Comment({"Options for the in world screen blocks"})
    @CFGSegment("screen_options")
    public static class Screen {
        @Name("max_resolution_x")
        @Comment({"The maximum value screen's horizontal resolution, in pixels"})
        @Translation("config.webdisplays.max_res_x")
        @IntRange(
            minV = 0,
            maxV = Integer.MAX_VALUE
        )
        @Default(
            valueI = 1920
        )
        public static int maxResolutionX = 1920;
        @Name("max_resolution_y")
        @Comment({"The maximum value screen's vertical resolution, in pixels"})
        @Translation("config.webdisplays.max_res_y")
        @IntRange(
            minV = 0,
            maxV = Integer.MAX_VALUE
        )
        @Default(
            valueI = 1080
        )
        public static int maxResolutionY = 1080;
        @Name("max_width")
        @Comment({"The maximum width for the screen multiblock, in blocks"})
        @Translation("config.webdisplays.max_width")
        @IntRange(
            minV = 0,
            maxV = Integer.MAX_VALUE
        )
        @Default(
            valueI = 16
        )
        public static int maxScreenSizeX = 16;
        @Name("max_height")
        @Comment({"The maximum height for the screen multiblock, in blocks"})
        @Translation("config.webdisplays.max_height")
        @IntRange(
            minV = 0,
            maxV = Integer.MAX_VALUE
        )
        @Default(
            valueI = 16
        )
        public static int maxScreenSizeY = 16;
    }

    @Comment({"Video synchronization options"})
    @CFGSegment("video_sync")
    public static class VideoSync {
        @Name("enabled")
        @Comment({"Enable experimental video synchronization feature"})
        @Translation("config.webdisplays.video_sync.enabled")
        @Default(
            valueBoolean = true
        )
        public static boolean enabled = true;
        @Name("sync_whitelist")
        @Comment({"Extra HTML5 domains. YouTube and Bilibili VOD pages are built in."})
        @Translation("config.webdisplays.video_sync.whitelist")
        @Default(
            valueStr = "youtube.com,youtu.be"
        )
        public static String[] syncWhitelist = new String[]{"youtube.com", "youtu.be"};
        @Name("sync_tolerance")
        @Comment({"Maximum time difference (seconds) before forcing a seek"})
        @Translation("config.webdisplays.video_sync.tolerance")
        @DoubleRange(
            minV = 0.1,
            maxV = 10.0
        )
        @Default(
            valueD = 2.0
        )
        public static double syncToleranceSeconds = 2.0;
    }
}
