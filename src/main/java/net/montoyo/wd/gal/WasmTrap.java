package net.montoyo.wd.gal;

import java.util.regex.Pattern;

/** Local player diagnostics. Never copy arbitrary JS errors or URLs into Minecraft logs. */
record WasmTrap(String kind, String frames, String thread) {
    private static final String FRAME = "[0-9]{1,8}@0x[0-9a-fA-F]{1,12}";
    private static final Pattern MESSAGE = Pattern.compile(
            "TRAP:(table|signature|unreachable|other):((?:" + FRAME + "(?:," + FRAME + "){0,7})?)(?::(main|worker))?");
    private static final WasmTrap UNKNOWN = new WasmTrap("other", "", "unknown");

    static WasmTrap parse(String raw) {
        if (raw.length() > 240) return UNKNOWN;
        var match = MESSAGE.matcher(raw);
        if (!match.matches()) return UNKNOWN;
        return new WasmTrap(match.group(1), match.group(2), match.group(3) == null ? "unknown" : match.group(3));
    }
}
