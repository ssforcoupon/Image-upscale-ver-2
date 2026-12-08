package com.sharpscale.meta;

/**
 * Adjusts an EXIF block so it is truthful for the upscaled file, WITHOUT moving any data
 * (so MakerNote and other absolute offsets stay valid):
 * <ul>
 *   <li>Orientation is set to 1, because the app already rotated the pixels.</li>
 *   <li>PixelXDimension / PixelYDimension (and ImageWidth / ImageLength when present) get the new size.</li>
 *   <li>The thumbnail IFD is unlinked, since it would show the old image.</li>
 * </ul>
 * Returns null if the block is malformed; the caller then skips EXIF rather than writing something wrong.
 */
final class ExifPatch {
    private ExifPatch() {}

    static byte[] normalize(byte[] src, int w, int h) {
        try {
            byte[] t = src.clone();
            if (t.length < 8) return null;
            boolean le;
            if (t[0] == 'I' && t[1] == 'I') le = true;
            else if (t[0] == 'M' && t[1] == 'M') le = false;
            else return null;
            if (u16(t, 2, le) != 42) return null;
            int ifd0 = (int) u32(t, 4, le);
            patchIfd0(t, ifd0, le, w, h);
            return t;
        } catch (RuntimeException e) { // index out of range, bad offsets...
            return null;
        }
    }

    private static void patchIfd0(byte[] t, int off, boolean le, int w, int h) {
        int n = u16(t, off, le);
        int exifIfd = -1;
        for (int i = 0; i < n; i++) {
            int e = off + 2 + i * 12;
            int tag = u16(t, e, le);
            switch (tag) {
                case 0x0112: // Orientation
                    setNumber(t, e, le, 1);
                    break;
                case 0x0100:
                    setNumber(t, e, le, w);
                    break;
                case 0x0101:
                    setNumber(t, e, le, h);
                    break;
                case 0x8769:
                    exifIfd = (int) u32(t, e + 8, le);
                    break;
                default:
                    break;
            }
        }
        if (exifIfd > 0) patchExifIfd(t, exifIfd, le, w, h);
        // unlink IFD1 (thumbnail)
        int next = off + 2 + n * 12;
        w32(t, next, le, 0);
    }

    private static void patchExifIfd(byte[] t, int off, boolean le, int w, int h) {
        int n = u16(t, off, le);
        for (int i = 0; i < n; i++) {
            int e = off + 2 + i * 12;
            int tag = u16(t, e, le);
            if (tag == 0xA002) setNumber(t, e, le, w);
            else if (tag == 0xA003) setNumber(t, e, le, h);
        }
    }

    /** Overwrites a count-1 SHORT/LONG entry in place, widening SHORT to LONG when the value does not fit. */
    private static void setNumber(byte[] t, int entry, boolean le, int value) {
        int type = u16(t, entry + 2, le);
        long count = u32(t, entry + 4, le);
        if (count != 1 || (type != 3 && type != 4)) return;
        if (type == 3 && value > 0xFFFF) {
            w16(t, entry + 2, le, 4);
            type = 4;
        }
        if (type == 3) {
            w16(t, entry + 8, le, value);
            w16(t, entry + 10, le, 0);
        } else {
            w32(t, entry + 8, le, value);
        }
    }

    private static int u16(byte[] b, int o, boolean le) {
        return le ? ((b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8)) : (((b[o] & 0xFF) << 8) | (b[o + 1] & 0xFF));
    }

    private static long u32(byte[] b, int o, boolean le) {
        long v;
        if (le) v = (b[o] & 0xFFL) | ((b[o + 1] & 0xFFL) << 8) | ((b[o + 2] & 0xFFL) << 16) | ((b[o + 3] & 0xFFL) << 24);
        else v = ((b[o] & 0xFFL) << 24) | ((b[o + 1] & 0xFFL) << 16) | ((b[o + 2] & 0xFFL) << 8) | (b[o + 3] & 0xFFL);
        return v;
    }

    private static void w16(byte[] b, int o, boolean le, int v) {
        if (le) { b[o] = (byte) v; b[o + 1] = (byte) (v >> 8); }
        else { b[o] = (byte) (v >> 8); b[o + 1] = (byte) v; }
    }

    private static void w32(byte[] b, int o, boolean le, int v) {
        if (le) { b[o] = (byte) v; b[o + 1] = (byte) (v >> 8); b[o + 2] = (byte) (v >> 16); b[o + 3] = (byte) (v >> 24); }
        else { b[o] = (byte) (v >> 24); b[o + 1] = (byte) (v >> 16); b[o + 2] = (byte) (v >> 8); b[o + 3] = (byte) v; }
    }
}
