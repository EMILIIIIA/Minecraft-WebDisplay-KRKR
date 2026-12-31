import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import javax.imageio.ImageIO;

/** Offline comparison of fixture surfaces. Requires only a headless JDK 21. */
public final class FrameConsensus {
    record Area(int x, int y, int width, int height) {
        static Area parse(String spec, BufferedImage image) {
            if ("full".equals(spec)) return new Area(0, 0, image.getWidth(), image.getHeight());
            int[] a = Arrays.stream(spec.split(",", -1)).mapToInt(Integer::parseInt).toArray();
            if (a.length != 4) throw new IllegalArgumentException("Expected x,y,width,height");
            return new Area(a[0], a[1], a[2], a[3]);
        }
    }
    record Delta(int different, int strong, int firstLine, int lastLine,
                 int whiteRef, int whitePeer, double meanRgbError) {}

    private static boolean bright(int argb) {
        return (argb >>> 24) >= 225 && (argb >> 16 & 255) >= 225 &&
               (argb >> 8 & 255) >= 225 && (argb & 255) >= 225;
    }

    static Delta compare(BufferedImage a, BufferedImage b, Area area) {
        if (a.getWidth() != b.getWidth() || a.getHeight() != b.getHeight())
            throw new IllegalArgumentException("Surface sizes differ");
        if (area.x < 0 || area.y < 0 || area.width < 1 || area.height < 1 ||
                area.x > a.getWidth() - area.width || area.y > a.getHeight() - area.height)
            throw new IllegalArgumentException("Area outside surface");
        int different = 0, strong = 0, first = -1, last = -1, left = 0, right = 0;
        long error = 0;
        for (int y = area.y; y < area.y + area.height; y++) {
            for (int x = area.x; x < area.x + area.width; x++) {
                int p = a.getRGB(x, y), q = b.getRGB(x, y);
                if (bright(p)) left++;
                if (bright(q)) right++;
                if (p == q) continue;
                different++;
                int d = 0;
                for (int shift = 0; shift <= 16; shift += 8)
                    d += Math.abs((p >> shift & 255) - (q >> shift & 255));
                error += d;
                if (d > 42 || (p >>> 24) != (q >>> 24)) {
                    if (first < 0) first = y;
                    last = y;
                    strong++;
                }
            }
        }
        return new Delta(different, strong, first, last, left, right, error / (3d * area.width * area.height));
    }

    private static BufferedImage read(Path dir, String role, String tag) throws IOException {
        if (!tag.matches("[A-Za-z0-9_-]+")) throw new IllegalArgumentException("Invalid capture tag");
        Path path = dir.resolve("surface-" + role + "-" + tag + ".png");
        BufferedImage image = ImageIO.read(path.toFile());
        if (image == null) throw new IOException("Unreadable surface " + path);
        return image;
    }

    private static void mustReject(Runnable action) {
        try { action.run(); }
        catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("Expected invalid surface or area");
    }

    static void selfTest() {
        BufferedImage a = new BufferedImage(5, 4, BufferedImage.TYPE_INT_ARGB);
        BufferedImage b = new BufferedImage(5, 4, BufferedImage.TYPE_INT_ARGB);
        var all = Area.parse("full", a);
        if (compare(a, b, all).different != 0) throw new AssertionError("Equal");
        a.setRGB(3, 3, 0xffffffff);
        b.setRGB(3, 3, 0xff000000);
        a.setRGB(0, 1, 0x0000002a);
        a.setRGB(0, 2, 0x0000002b);
        a.setRGB(2, 2, 0xff000000);
        Delta d = compare(a, b, all);
        if (d.different != 4 || d.strong != 3 || d.firstLine != 2 || d.lastLine != 3 ||
            d.whiteRef != 1 || d.whitePeer != 0 || d.meanRgbError != 850 / 60d)
            throw new AssertionError(d);
        var lower = compare(a, b, Area.parse("3,3,2,1", a));
        if (lower.different != 1 || lower.strong != 1 || lower.meanRgbError != 127.5)
            throw new AssertionError(lower);
        mustReject(() -> compare(a, b, new Area(Integer.MAX_VALUE, 0, 1, 1)));
        mustReject(() -> compare(a, b, new Area(0, 0, 0, 4)));
        mustReject(() -> compare(a, new BufferedImage(5, 5, BufferedImage.TYPE_INT_ARGB), all));
        System.out.println("FrameConsensus self-test passed");
    }

    public static void main(String[] args) throws IOException {
        if (args.length == 1 && args[0].equals("--self-test")) { selfTest(); return; }
        if (args.length < 3)
            throw new IllegalArgumentException("signals (full|x,y,width,height) tag [ref=tag ...] [--strict]");
        ImageIO.setUseCache(false);
        Path dir = Path.of(args[0]);
        int end = args.length;
        boolean strict = "--strict".equals(args[end - 1]);
        if (strict) end--;
        if (end < 3) throw new IllegalArgumentException("At least one capture required");
        System.out.println("origin,tag,role,x,y,width,height,different,strong,firstLine,lastLine,whiteRef,whitePeer,mae");
        boolean changed = false;
        for (int i = 2; i < end; i++) {
            var tags = args[i].split("=", -1);
            if (tags.length > 2) throw new IllegalArgumentException("Expected tag or ref=tag");
            String origin = tags[0], tag = tags[tags.length - 1];
            BufferedImage a = read(dir, "host", origin);
            Area area = Area.parse(args[1], a);
            for (String role : List.of("host", "guest", "third")) {
                if (role.equals("host") && origin.equals(tag)) continue;
                Delta d = compare(a, read(dir, role, tag), area);
                changed |= d.strong > 0;
                System.out.printf(Locale.ROOT, "%s,%s,%s,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%.4f%n",
                        origin, tag, role, area.x, area.y, area.width, area.height, d.different,
                        d.strong, d.firstLine, d.lastLine, d.whiteRef, d.whitePeer, d.meanRgbError);
            }
        }
        if (strict && changed) throw new AssertionError("Different pixels above threshold");
    }
}
