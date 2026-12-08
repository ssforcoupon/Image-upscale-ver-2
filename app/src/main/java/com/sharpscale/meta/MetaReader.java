package com.sharpscale.meta;

import java.io.BufferedInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.util.Arrays;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/** Streams through a JPEG / PNG / WebP file and collects EXIF, XMP, IPTC and Content Credentials. Never reads pixel data. */
public final class MetaReader {
    static final String XMP_NS = "http://ns.adobe.com/xap/1.0/";
    private static final Charset LATIN1 = Charset.forName("ISO-8859-1");
    private static final int MAX_ITEM = 32 * 1024 * 1024;

    private MetaReader() {}

    public static Meta read(InputStream raw) throws IOException {
        BufferedInputStream in = new BufferedInputStream(raw, 1 << 16);
        in.mark(16);
        byte[] head = new byte[12];
        int n = readUpTo(in, head);
        in.reset();
        Meta m = new Meta();
        if (n >= 3 && (head[0] & 0xFF) == 0xFF && (head[1] & 0xFF) == 0xD8) {
            m.container = Container.JPEG;
            readJpeg(in, m);
        } else if (n >= 8 && (head[0] & 0xFF) == 0x89 && head[1] == 'P' && head[2] == 'N' && head[3] == 'G') {
            m.container = Container.PNG;
            readPng(in, m);
        } else if (n >= 12 && head[0] == 'R' && head[1] == 'I' && head[2] == 'F' && head[3] == 'F'
                && head[8] == 'W' && head[9] == 'E' && head[10] == 'B' && head[11] == 'P') {
            m.container = Container.WEBP;
            readWebp(in, m);
        }
        return m;
    }

    // ------------------------------------------------------------------ JPEG

    private static void readJpeg(InputStream in, Meta m) throws IOException {
        skipFully(in, 2);
        while (true) {
            int b = in.read();
            if (b < 0) return;
            if (b != 0xFF) continue;
            int mk = in.read();
            while (mk == 0xFF) mk = in.read();
            if (mk < 0 || mk == 0xD9 || mk == 0xDA) return;
            if (mk == 0x00 || mk == 0x01 || (mk >= 0xD0 && mk <= 0xD8)) continue;
            int hi = in.read(), lo = in.read();
            if (hi < 0 || lo < 0) return;
            int plen = ((hi << 8) | lo) - 2;
            if (plen < 0) return;
            if (mk != 0xE1 && mk != 0xED && mk != 0xEB) {
                skipFully(in, plen);
                continue;
            }
            byte[] p = new byte[plen];
            readFully(in, p);
            if (mk == 0xE1) {
                if (startsWith(p, "Exif\0\0") && m.exif == null) {
                    m.exif = Arrays.copyOfRange(p, 6, p.length);
                } else if (startsWith(p, XMP_NS + "\0") && m.xmp == null) {
                    m.xmp = Arrays.copyOfRange(p, XMP_NS.length() + 1, p.length);
                }
            } else if (mk == 0xED) {
                if (startsWith(p, "Photoshop 3.0") && m.iptc == null) m.iptc = p;
            } else { // 0xEB: APP11, JPEG XT / JUMBF (C2PA)
                if (p.length > 8 && p[0] == 'J' && p[1] == 'P') m.credentials.add(p);
            }
        }
    }

    // ------------------------------------------------------------------ PNG

    private static void readPng(InputStream in, Meta m) throws IOException {
        skipFully(in, 8);
        while (true) {
            byte[] h = new byte[8];
            if (readUpTo(in, h) < 8) return;
            long len = u32be(h, 0);
            String type = new String(h, 4, 4, LATIN1);
            if (type.equals("IEND")) return;
            boolean want = type.equals("eXIf") || type.equals("iTXt") || type.equals("caBX");
            if (!want || len > MAX_ITEM) {
                skipFully(in, len + 4);
                continue;
            }
            byte[] d = new byte[(int) len];
            readFully(in, d);
            skipFully(in, 4); // CRC
            if (type.equals("eXIf")) {
                if (m.exif == null) m.exif = d;
            } else if (type.equals("caBX")) {
                m.credentials.add(d);
            } else if (m.xmp == null) {
                byte[] x = parseItxtXmp(d);
                if (x != null) m.xmp = x;
            }
        }
    }

    private static byte[] parseItxtXmp(byte[] d) {
        int k = indexOf(d, 0, (byte) 0);
        if (k <= 0) return null;
        if (!new String(d, 0, k, LATIN1).equals("XML:com.adobe.xmp")) return null;
        int pos = k + 1;
        if (pos + 2 > d.length) return null;
        int compressed = d[pos] & 0xFF;
        pos += 2;                                   // compression flag + method
        int e = indexOf(d, pos, (byte) 0);          // language tag
        if (e < 0) return null;
        pos = e + 1;
        e = indexOf(d, pos, (byte) 0);              // translated keyword
        if (e < 0) return null;
        pos = e + 1;
        byte[] text = Arrays.copyOfRange(d, pos, d.length);
        if (compressed == 0) return text;
        try {
            Inflater inf = new Inflater();
            inf.setInput(text);
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            while (!inf.finished() && !inf.needsInput()) {
                int c = inf.inflate(buf);
                if (c == 0 && (inf.needsDictionary() || inf.needsInput())) break;
                bo.write(buf, 0, c);
                if (bo.size() > MAX_ITEM) break;
            }
            inf.end();
            return bo.toByteArray();
        } catch (DataFormatException ex) {
            return null;
        }
    }

    // ------------------------------------------------------------------ WebP

    private static void readWebp(InputStream in, Meta m) throws IOException {
        skipFully(in, 12);
        while (true) {
            byte[] h = new byte[8];
            if (readUpTo(in, h) < 8) return;
            String type = new String(h, 0, 4, LATIN1);
            long size = u32le(h, 4);
            long padded = size + (size & 1);
            boolean want = type.equals("EXIF") || type.equals("XMP ") || type.equals("C2PA");
            if (!want || size > MAX_ITEM) {
                skipFully(in, padded);
                continue;
            }
            byte[] d = new byte[(int) size];
            readFully(in, d);
            skipFully(in, padded - size);
            if (type.equals("EXIF")) {
                if (m.exif == null) m.exif = startsWith(d, "Exif\0\0") ? Arrays.copyOfRange(d, 6, d.length) : d;
            } else if (type.equals("XMP ")) {
                if (m.xmp == null) m.xmp = d;
            } else {
                m.credentials.add(d);
            }
        }
    }

    // ------------------------------------------------------------------ io helpers

    static boolean startsWith(byte[] d, String prefix) {
        byte[] p = prefix.getBytes(LATIN1);
        if (d.length < p.length) return false;
        for (int i = 0; i < p.length; i++) if (d[i] != p[i]) return false;
        return true;
    }

    private static int indexOf(byte[] d, int from, byte v) {
        for (int i = from; i < d.length; i++) if (d[i] == v) return i;
        return -1;
    }

    static long u32be(byte[] b, int o) {
        return ((long) (b[o] & 0xFF) << 24) | ((b[o + 1] & 0xFF) << 16) | ((b[o + 2] & 0xFF) << 8) | (b[o + 3] & 0xFF);
    }

    static long u32le(byte[] b, int o) {
        return ((long) (b[o + 3] & 0xFF) << 24) | ((b[o + 2] & 0xFF) << 16) | ((b[o + 1] & 0xFF) << 8) | (b[o] & 0xFF);
    }

    static int readUpTo(InputStream in, byte[] b) throws IOException {
        int off = 0;
        while (off < b.length) {
            int n = in.read(b, off, b.length - off);
            if (n < 0) break;
            off += n;
        }
        return off;
    }

    static void readFully(InputStream in, byte[] b) throws IOException {
        if (readUpTo(in, b) < b.length) throw new EOFException();
    }

    static void skipFully(InputStream in, long n) throws IOException {
        while (n > 0) {
            long s = in.skip(n);
            if (s <= 0) {
                if (in.read() < 0) throw new EOFException();
                s = 1;
            }
            n -= s;
        }
    }
}
