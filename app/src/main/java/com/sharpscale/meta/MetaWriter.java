package com.sharpscale.meta;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.zip.CRC32;

/**
 * Copies a freshly encoded image (JPEG, PNG or WebP) to {@code out} while inserting preserved metadata.
 * Only the file header is touched; pixel data is streamed through unchanged, so it works for huge images.
 */
public final class MetaWriter {
    private static final Charset LATIN1 = Charset.forName("ISO-8859-1");
    private static final int MAX_JPEG_SEGMENT = 65533;

    private MetaWriter() {}

    public static final class Options {
        public boolean keepMetadata = true;
        public boolean keepCredentials = true;
        public boolean hasAlpha;
        /** Pixel size of the encoded image (used to correct EXIF/XMP and the WebP canvas). */
        public int width, height;
    }

    public static final class Result {
        public boolean exif, xmp, iptc, credentials;
        public final List<String> notes = new ArrayList<String>();

        /** e.g. "EXIF, XMP, Content Credentials", or "" when nothing was written. */
        public String keptSummary() {
            List<String> k = new ArrayList<String>();
            if (exif) k.add("EXIF");
            if (xmp) k.add("XMP");
            if (iptc) k.add("IPTC");
            if (credentials) k.add("Content Credentials");
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < k.size(); i++) {
                if (i > 0) sb.append(", ");
                sb.append(k.get(i));
            }
            return sb.toString();
        }
    }

    private static final class Payload {
        byte[] exif, xmp, iptc;
        List<byte[]> creds = Collections.emptyList();
    }

    public static Result transfer(InputStream encoded, OutputStream out, Container outContainer, Meta meta, Options o)
            throws IOException {
        Result r = new Result();
        Payload p = prepare(meta, outContainer, o, r);
        switch (outContainer) {
            case JPEG: writeJpeg(encoded, out, p, r); break;
            case PNG: writePng(encoded, out, p, r); break;
            case WEBP: writeWebp(encoded, out, p, o, r); break;
            default: copy(encoded, out); break;
        }
        return r;
    }

    private static Payload prepare(Meta meta, Container outC, Options o, Result r) {
        Payload p = new Payload();
        if (meta == null) return p;
        if (o.keepMetadata) {
            if (meta.exif != null) {
                p.exif = ExifPatch.normalize(meta.exif, o.width, o.height);
                if (p.exif == null) r.notes.add("EXIF could not be read safely, so it was skipped.");
            }
            if (meta.xmp != null) p.xmp = XmpPatch.normalize(meta.xmp, o.width, o.height);
            if (meta.iptc != null) {
                if (outC == Container.JPEG) p.iptc = meta.iptc;
                else r.notes.add("IPTC data can only be kept in JPEG output.");
            }
        }
        if (o.keepCredentials && meta.hasCredentials()) {
            if (meta.container == outC) p.creds = meta.credentials;
            else r.notes.add("Content Credentials can only be kept when the output format matches the original.");
        }
        return p;
    }

    // ------------------------------------------------------------------ JPEG

    private static void writeJpeg(InputStream raw, OutputStream out, Payload p, Result r) throws IOException {
        BufferedInputStream in = new BufferedInputStream(raw, 1 << 16);
        int a = in.read(), b = in.read();
        if (a != 0xFF || b != 0xD8) throw new IOException("Encoder output is not a JPEG");
        out.write(0xFF);
        out.write(0xD8);
        // keep the encoder's JFIF header first if there is one
        in.mark(8);
        int m0 = in.read(), m1 = in.read();
        if (m0 == 0xFF && m1 == 0xE0) {
            int len = (in.read() << 8) | in.read();
            byte[] seg = new byte[len - 2];
            MetaReader.readFully(in, seg);
            out.write(0xFF);
            out.write(0xE0);
            out.write(len >> 8);
            out.write(len & 0xFF);
            out.write(seg);
        } else {
            in.reset();
        }
        if (p.exif != null) {
            byte[] pl = concat("Exif\0\0".getBytes(LATIN1), p.exif);
            if (segment(out, 0xE1, pl)) r.exif = true; else r.notes.add("EXIF was too large for a JPEG header.");
        }
        if (p.xmp != null) {
            byte[] pl = concat((MetaReader.XMP_NS + "\0").getBytes(LATIN1), p.xmp);
            if (segment(out, 0xE1, pl)) r.xmp = true; else r.notes.add("XMP was too large for a JPEG header.");
        }
        if (p.iptc != null && segment(out, 0xED, p.iptc)) r.iptc = true;
        for (byte[] c : p.creds) {
            if (segment(out, 0xEB, c)) r.credentials = true;
        }
        copy(in, out);
    }

    private static boolean segment(OutputStream out, int marker, byte[] payload) throws IOException {
        if (payload.length > MAX_JPEG_SEGMENT) return false;
        int len = payload.length + 2;
        out.write(0xFF);
        out.write(marker);
        out.write(len >> 8);
        out.write(len & 0xFF);
        out.write(payload);
        return true;
    }

    // ------------------------------------------------------------------ PNG

    private static void writePng(InputStream raw, OutputStream out, Payload p, Result r) throws IOException {
        BufferedInputStream in = new BufferedInputStream(raw, 1 << 16);
        byte[] sig = new byte[8];
        MetaReader.readFully(in, sig);
        out.write(sig);
        byte[] h = new byte[8];
        MetaReader.readFully(in, h);
        out.write(h);
        copyN(in, out, MetaReader.u32be(h, 0) + 4); // IHDR data + CRC
        if (p.exif != null) { chunk(out, "eXIf", p.exif); r.exif = true; }
        if (p.xmp != null) {
            byte[] head = "XML:com.adobe.xmp\0\0\0\0\0".getBytes(LATIN1); // keyword, NUL, flags, empty lang, empty keyword
            chunk(out, "iTXt", concat(head, p.xmp));
            r.xmp = true;
        }
        for (byte[] c : p.creds) { chunk(out, "caBX", c); r.credentials = true; }
        copy(in, out);
    }

    private static void chunk(OutputStream out, String type, byte[] data) throws IOException {
        byte[] t = type.getBytes(LATIN1);
        out.write(be32(data.length));
        out.write(t);
        out.write(data);
        CRC32 crc = new CRC32();
        crc.update(t);
        crc.update(data);
        out.write(be32((int) crc.getValue()));
    }

    // ------------------------------------------------------------------ WebP

    private static void writeWebp(InputStream raw, OutputStream out, Payload p, Options o, Result r) throws IOException {
        BufferedInputStream in = new BufferedInputStream(raw, 1 << 16);
        byte[] hdr = new byte[12];
        MetaReader.readFully(in, hdr);
        if (hdr[0] != 'R' || hdr[8] != 'W') throw new IOException("Encoder output is not a WebP");
        byte[] ch = new byte[8];
        MetaReader.readFully(in, ch);
        boolean extended = ch[0] == 'V' && ch[1] == 'P' && ch[2] == '8' && ch[3] == 'X';

        List<byte[]> tail = new ArrayList<byte[]>();
        int flags = 0;
        if (p.exif != null) { tail.add(riffChunk("EXIF", p.exif)); flags |= 0x08; r.exif = true; }
        if (p.xmp != null) { tail.add(riffChunk("XMP ", p.xmp)); flags |= 0x04; r.xmp = true; }
        for (byte[] c : p.creds) { tail.add(riffChunk("C2PA", c)); r.credentials = true; }
        long added = 0;
        for (byte[] t : tail) added += t.length;

        byte[] vp8x = new byte[10];
        if (extended) {
            MetaReader.readFully(in, vp8x);
            vp8x[0] = (byte) (vp8x[0] | flags);
        } else {
            vp8x[0] = (byte) (flags | (o.hasAlpha ? 0x10 : 0));
            put24(vp8x, 4, o.width - 1);
            put24(vp8x, 7, o.height - 1);
            added += 18;
        }
        long riffSize = MetaReader.u32le(hdr, 4) + added;
        out.write(new byte[]{'R', 'I', 'F', 'F'});
        out.write(le32(riffSize));
        out.write(new byte[]{'W', 'E', 'B', 'P'});
        if (extended) {
            out.write(ch);
            out.write(vp8x);
        } else {
            out.write(new byte[]{'V', 'P', '8', 'X'});
            out.write(le32(10));
            out.write(vp8x);
            out.write(ch);
        }
        copy(in, out);
        for (byte[] t : tail) out.write(t);
    }

    private static byte[] riffChunk(String type, byte[] payload) {
        int pad = payload.length & 1;
        byte[] b = new byte[8 + payload.length + pad];
        System.arraycopy(type.getBytes(LATIN1), 0, b, 0, 4);
        System.arraycopy(le32(payload.length), 0, b, 4, 4);
        System.arraycopy(payload, 0, b, 8, payload.length);
        return b;
    }

    private static void put24(byte[] b, int o, int v) {
        b[o] = (byte) v;
        b[o + 1] = (byte) (v >> 8);
        b[o + 2] = (byte) (v >> 16);
    }

    // ------------------------------------------------------------------ helpers

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] r = new byte[a.length + b.length];
        System.arraycopy(a, 0, r, 0, a.length);
        System.arraycopy(b, 0, r, a.length, b.length);
        return r;
    }

    private static byte[] be32(int v) {
        return new byte[]{(byte) (v >> 24), (byte) (v >> 16), (byte) (v >> 8), (byte) v};
    }

    private static byte[] le32(long v) {
        return new byte[]{(byte) v, (byte) (v >> 8), (byte) (v >> 16), (byte) (v >> 24)};
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[1 << 16];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
    }

    private static void copyN(InputStream in, OutputStream out, long n) throws IOException {
        byte[] buf = new byte[1 << 14];
        while (n > 0) {
            int c = in.read(buf, 0, (int) Math.min(buf.length, n));
            if (c < 0) throw new java.io.EOFException();
            out.write(buf, 0, c);
            n -= c;
        }
    }
}
