/*
 * Copyright (C) 2018 BARBOTIN Nicolas
 */
package net.montoyo.wd.utilities;

import java.net.URI;
import java.net.URL;
import java.util.Locale;
import javax.annotation.Nullable;
import net.montoyo.wd.config.CommonConfig;

/** Keys deliberately omit unrelated share, tracking, autoplay and start-time parameters. */
public enum VideoType {
    YOUTUBE, YOUTUBE_EMBED, BILIBILI, GENERIC_HTML5;

    public record Media(VideoType type, String key) {}
    public boolean supportsSync() { return true; }

    private static String param(URI uri, String name) {
        String query = uri.getRawQuery();
        if (query != null) for (String part : query.split("&")) {
            if (part.startsWith(name + "=")) return part.substring(name.length() + 1);
        }
        return "";
    }

    private static String firstSegment(String path) {
        int index = path.indexOf('/');
        return index < 0 ? path : path.substring(0, index);
    }

    private static boolean biliHost(String host) {
        return host.equals("bilibili.com") || host.equals("www.bilibili.com") ||
                host.equals("m.bilibili.com") || host.equals("player.bilibili.com");
    }

    @Nullable
    public static Media identify(String link) {
        if (link == null || link.isBlank()) return null;
        try {
            URI uri = URI.create(link);
            if (!"https".equalsIgnoreCase(uri.getScheme()) && !"http".equalsIgnoreCase(uri.getScheme())) return null;
            if (uri.getHost() == null) return null;
            String host = uri.getHost().toLowerCase(Locale.ROOT);
            String path = uri.getPath();
            if (biliHost(host)) {
                String vid, ep = "", cid = "";
                if (path.startsWith("/video/")) vid = firstSegment(path.substring(7));
                else if (path.startsWith("/bangumi/play/ep")) {
                    ep = firstSegment(path.substring("/bangumi/play/ep".length()));
                    vid = "";
                } else if (host.equals("player.bilibili.com") && path.equals("/player.html")) {
                    ep = param(uri, "episodeId");
                    cid = param(uri, "cid");
                    vid = param(uri, "bvid");
                    if (vid.isEmpty()) vid = "av" + param(uri, "aid");
                } else return null;
                if (ep.matches("[1-9][0-9]{0,18}")) return new Media(BILIBILI, "bili:ep" + ep);
                if (!vid.matches("(?i:BV)[A-Za-z0-9]{10}|(?i:av)[0-9]{1,19}")) return null;
                vid = (vid.regionMatches(true,0,"BV",0,2) ? "BV" : "av") + vid.substring(2);
                String page = param(uri, "p");
                String part = cid.matches("[1-9][0-9]{0,18}") ? "cid" + cid :
                        "p" + (page.matches("[1-9][0-9]{0,5}") ? page : "1");
                return new Media(BILIBILI, "bili:" + vid + ":" + part);
            }
            if (host.equals("b23.tv")) {
                String id = firstSegment(path.substring(Math.min(1, path.length())));
                return id.matches("[A-Za-z0-9_-]{1,40}") ? new Media(BILIBILI, "short:" + id) : null;
            }
            if (host.equals("youtu.be") || host.equals("www.youtube.com") || host.equals("youtube.com")
                    || host.equals("m.youtube.com") || host.equals("www.youtube-nocookie.com")) {
                boolean embed = path.startsWith("/embed/");
                String vid = host.equals("youtu.be") ? firstSegment(path.substring(Math.min(1,path.length())))
                        : embed ? firstSegment(path.substring(7)) : path.equals("/watch") ? param(uri, "v") : "";
                return vid.matches("[a-zA-Z0-9_-]{1,64}") ? new Media(embed ? YOUTUBE_EMBED : YOUTUBE, "yt:" + vid) : null;
            }
            // Optional explicitly configured HTML5 sites. No cross-origin iframe traversal.
            if (isInSyncWhitelist(host))
                return new Media(GENERIC_HTML5, "html:" + java.util.UUID.nameUUIDFromBytes(link.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (IllegalArgumentException ignored) { }
        return null;
    }

    /** A browser can navigate from a site landing page, change part, or follow an AV/short link.
     * Receivers still require their own exact current video and part before applying a sample. */
    public static boolean samePlatform(String configuredUrl, String actualKey) {
        if (configuredUrl == null) return false;
        try {
            URI url = URI.create(configuredUrl);
            if (url.getHost() == null || !("https".equalsIgnoreCase(url.getScheme()) ||
                    "http".equalsIgnoreCase(url.getScheme()))) return false;
            String host = url.getHost().toLowerCase(Locale.ROOT);
            if (biliHost(host) || host.equals("b23.tv"))
                return actualKey.matches("bili:(ep[0-9]{1,19}|(BV[A-Za-z0-9]{10}|av[0-9]{1,19}):(cid[0-9]{1,19}|p[0-9]{1,6}))");
            return (host.equals("www.youtube.com") || host.equals("youtube.com") || host.equals("m.youtube.com")
                    || host.equals("youtu.be") || host.equals("www.youtube-nocookie.com"))
                    && actualKey.matches("yt:[A-Za-z0-9_-]{1,64}");
        } catch (IllegalArgumentException ignored) { return false; }
    }

    public static boolean isInSyncWhitelist(String host) {
        String[] whitelist = CommonConfig.VideoSync.syncWhitelist;
        if (whitelist == null) return false;
        String lower = host.toLowerCase(Locale.ROOT);
        for (String entry : whitelist) {
            String domain = entry.trim().toLowerCase(Locale.ROOT);
            if (domain.startsWith("www.")) domain = domain.substring(4);
            if (!domain.isEmpty() && (domain.equals("*") || lower.equals(domain) || lower.endsWith("." + domain))) return true;
        }
        return false;
    }

    public static boolean isSyncEnabledForURL(String url) {
        return CommonConfig.VideoSync.enabled && identify(url) != null;
    }

    @Nullable public static VideoType getTypeFromURL(URL url) { return getTypeFromURL(url.toString()); }
    @Nullable public static VideoType getTypeFromURL(String url) {
        var media = identify(url);
        return media == null ? null : media.type();
    }

    public String getVideoIDFromURL(URL url) {
        var media = identify(url.toString());
        return media != null && media.key().startsWith("yt:") ? media.key().substring(3) : "";
    }

    public String getURLFromID(String id, boolean autoplay) {
        String base = switch (this) {
            case YOUTUBE -> "https://www.youtube.com/watch?v=" + id + (autoplay ? "&autoplay=1" : "");
            case YOUTUBE_EMBED -> "https://www.youtube.com/embed/" + id + (autoplay ? "?autoplay=1" : "");
            default -> "";
        };
        return base;
    }
}
