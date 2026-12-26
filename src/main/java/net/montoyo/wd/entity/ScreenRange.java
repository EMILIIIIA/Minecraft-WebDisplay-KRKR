package net.montoyo.wd.entity;

/** Distances are in world blocks, independent of texture resolution and rotation. */
public final class ScreenRange {
    public static final double BASE = 42.0;
    public static final double GAP = 2.0;
    private ScreenRange() {}

    private static double extra(int width, int height) {
        return 2.0 * (Math.max(1, Math.max(width, height)) - 1);
    }

    public static double load(int width, int height, double configured) {
        return Math.max(BASE, configured) + extra(width, height);
    }

    public static double unload(int width, int height, double configuredLoad, double configuredUnload) {
        return Math.max(load(width, height, configuredLoad) + GAP, configuredUnload + extra(width, height));
    }

    public static boolean active(int width, int height, double distanceSquared, boolean wasActive,
                                 double configuredLoad, double configuredUnload) {
        double limit = wasActive ? unload(width, height, configuredLoad, configuredUnload)
                                 : load(width, height, configuredLoad);
        return distanceSquared <= limit * limit;
    }

    // Server broadcasts originate at the anchor block, not the face centre.
    // Include the diagonal offset and the viewer's eye-to-block difference.
    public static double audience(int width, int height) {
        return Math.max(64.0, unload(width, height, BASE, BASE + GAP)
                + Math.hypot(width, height) * 0.5 + 2.0);
    }
}
