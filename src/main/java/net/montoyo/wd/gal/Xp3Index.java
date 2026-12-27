package net.montoyo.wd.gal;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.zip.InflaterInputStream;

/** Looks only at file names in an ordinary XP3 directory. Never opens an archived script. */
final class Xp3Index {
    private Xp3Index() {}
    private static final int MAX_INDEX = 16 << 20;
    private static final int FILE = 0x656c6946; // "File" in little-endian order
    private static final int INFO = 0x6f666e69; // "info"

    // The caller has already verified the XP3 header. Unknown formats need an explicit entry.
    static boolean hasStartup(InputStream source, long length) throws IOException {
        try (var in = new DataInputStream(source)) {
            in.skipNBytes(11);
            long position = 19, offset = Long.reverseBytes(in.readLong());
            int budget = MAX_INDEX;
            for (int i = 0; i < 8; i++) {
                if (offset < position || offset > length - 9) return false;
                in.skipNBytes(offset - position);
                int flags = in.readUnsignedByte();
                if ((flags & ~0x81) != 0) return false;
                boolean compressed = (flags & 1) != 0;
                long stored = Long.reverseBytes(in.readLong());
                long raw = compressed ? Long.reverseBytes(in.readLong()) : stored;
                position = offset + (compressed ? 17 : 9);
                if (stored < 0 || stored > MAX_INDEX || stored > length - position || raw < 0 || raw > budget)
                    return false;
                budget -= (int)raw;
                byte[] bytes = new byte[(int)stored];
                in.readFully(bytes);
                if (compressed) {
                    try (var data = new InflaterInputStream(new ByteArrayInputStream(bytes))) {
                        bytes = new byte[(int)raw];
                        new DataInputStream(data).readFully(bytes);
                        if (data.read() != -1) return false;
                    }
                }
                if (containsStartup(ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN))) return true;
                if ((flags & 0x80) == 0) return false;
                position += stored + 8;
                offset = Long.reverseBytes(in.readLong());
            }
            return false;
        } catch (EOFException | java.util.zip.ZipException unsupported) {
            return false;
        }
    }

    private static boolean containsStartup(ByteBuffer index) {
        while (index.remaining() >= 12) {
            int type = index.getInt();
            long length = index.getLong();
            if (length < 0 || length > index.remaining()) return false;
            int end = index.position() + (int)length;
            if (type == FILE) {
                while (end - index.position() >= 12) {
                    int tag = index.getInt();
                    long size = index.getLong();
                    if (size < 0 || size > end - index.position()) return false;
                    int next = index.position() + (int)size;
                    if (tag == INFO && size >= 22) {
                        // Flags and two 64-bit sizes precede a UTF-16LE name.
                        index.position(index.position() + 20);
                        int chars = Short.toUnsignedInt(index.getShort());
                        if (chars == 11 && 2 * chars <= next - index.position()) {
                            String name = new String(index.array(), index.position(), chars * 2, StandardCharsets.UTF_16LE);
                            if (name.equalsIgnoreCase("startup.tjs") || name.equalsIgnoreCase("startup.tjb")) return true;
                        }
                    }
                    index.position(next);
                }
            }
            index.position(end);
        }
        return false;
    }
}
