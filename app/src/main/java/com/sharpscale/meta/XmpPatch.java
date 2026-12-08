package com.sharpscale.meta;

import java.nio.charset.Charset;
import java.util.regex.Pattern;

/**
 * XMP usually repeats EXIF facts (orientation, pixel size). Stale values would make some apps rotate the
 * result again or report the old size, so those few fields are rewritten. Everything else is left untouched.
 */
final class XmpPatch {
    private static final Charset LATIN1 = Charset.forName("ISO-8859-1"); // byte-transparent round trip

    private XmpPatch() {}

    static byte[] normalize(byte[] xmp, int w, int h) {
        if (xmp.length >= 2) {
            int a = xmp[0] & 0xFF, b = xmp[1] & 0xFF;
            if ((a == 0xFE && b == 0xFF) || (a == 0xFF && b == 0xFE)) return xmp; // UTF-16: leave alone
        }
        String s = new String(xmp, LATIN1);
        s = setValue(s, "tiff:Orientation", 1);
        s = setValue(s, "exif:PixelXDimension", w);
        s = setValue(s, "exif:PixelYDimension", h);
        s = setValue(s, "tiff:ImageWidth", w);
        s = setValue(s, "tiff:ImageLength", h);
        return s.getBytes(LATIN1);
    }

    private static String setValue(String s, String name, int value) {
        String q = Pattern.quote(name);
        // attribute form: tiff:Orientation="6"
        s = Pattern.compile("(?<a>" + q + "\\s*=\\s*[\"'])\\d+(?<b>[\"'])").matcher(s)
                .replaceAll("${a}" + value + "${b}");
        // element form: <tiff:Orientation>6</tiff:Orientation>
        s = Pattern.compile("(?<a><" + q + ">\\s*)\\d+(?<b>\\s*</" + q + ">)").matcher(s)
                .replaceAll("${a}" + value + "${b}");
        return s;
    }
}
