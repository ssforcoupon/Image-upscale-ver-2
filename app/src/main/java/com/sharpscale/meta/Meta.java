package com.sharpscale.meta;

import java.util.ArrayList;
import java.util.List;

/** Metadata blobs lifted out of an image file, still in their raw form. */
public final class Meta {
    /** Container the blobs came from. */
    public Container container = Container.OTHER;
    /** EXIF as a bare TIFF structure (starts with "II" or "MM"), without the JPEG "Exif\0\0" prefix. */
    public byte[] exif;
    /** XMP packet (UTF-8 XML). */
    public byte[] xmp;
    /** IPTC/Photoshop resources (JPEG APP13 payload). */
    public byte[] iptc;
    /**
     * Content Credentials (C2PA / JUMBF), kept in the source container's own raw form so they can be copied
     * byte-for-byte: JPEG = APP11 segment payloads, PNG = caBX chunk data, WebP = C2PA chunk data.
     */
    public final List<byte[]> credentials = new ArrayList<byte[]>();

    public boolean hasExif() { return exif != null; }
    public boolean hasXmp() { return xmp != null; }
    public boolean hasIptc() { return iptc != null; }
    public boolean hasCredentials() { return !credentials.isEmpty(); }
    public boolean isEmpty() { return !hasExif() && !hasXmp() && !hasIptc() && !hasCredentials(); }
}
