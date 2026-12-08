"""Builds sample source files (with EXIF/XMP/fake C2PA) and plain 'encoder output' files for MetaCheck."""
import io, os, struct, zlib, sys
from PIL import Image
out = sys.argv[1]; os.makedirs(out, exist_ok=True)
W, H = 640, 480            # size of the "upscaled" encoded outputs
SW, SH = 320, 240          # size of the sources (portrait-rotated via EXIF orientation)
TOKEN = b"C2PA-TEST-TOKEN-" + bytes(range(64))   # stands in for a JUMBF manifest

img = Image.effect_mandelbrot((SW, SH), (-2.2, -1.2, 1.0, 1.2), 40).convert("RGB")
exif = Image.Exif()
exif[0x010F] = "TestCam"; exif[0x0110] = "Model-X"; exif[0x0112] = 6; exif[0x0132] = "2026:12:08 10:00:00"
ifd = exif.get_ifd(0x8769); ifd[0xA002] = SW; ifd[0xA003] = SH; ifd[0x9003] = "2026:12:08 10:00:00"
gps = exif.get_ifd(0x8825); gps[1] = "N"; gps[2] = (26.0, 0.0, 0.0); gps[3] = "E"; gps[4] = (91.0, 0.0, 0.0)
xmp = (b'<?xpacket begin="\xef\xbb\xbf" id="W5M0MpCehiHzreSzNTczkc9d"?><x:xmpmeta xmlns:x="adobe:ns:meta/">'
       b'<rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#"><rdf:Description rdf:about="" '
       b'xmlns:tiff="http://ns.adobe.com/tiff/1.0/" xmlns:exif="http://ns.adobe.com/exif/1.0/" '
       b'xmlns:dc="http://purl.org/dc/elements/1.1/" tiff:Orientation="6" exif:PixelXDimension="320">'
       b'<exif:PixelYDimension>240</exif:PixelYDimension><dc:title>Test title</dc:title></rdf:Description></rdf:RDF>'
       b'</x:xmpmeta><?xpacket end="w"?>')

def crc_chunk(t, d): return struct.pack(">I", len(d)) + t + d + struct.pack(">I", zlib.crc32(t + d) & 0xffffffff)

# ---- sources
b = io.BytesIO(); img.save(b, "JPEG", exif=exif, quality=90); j = b.getvalue()
seg = b"JP" + b"\x00\x01" + b"\x00\x00\x00\x01" + struct.pack(">I", 8 + len(TOKEN)) + b"jumb" + TOKEN
app11 = b"\xff\xeb" + struct.pack(">H", len(seg) + 2) + seg
xmpseg = b"http://ns.adobe.com/xap/1.0/\x00" + xmp
app1x = b"\xff\xe1" + struct.pack(">H", len(xmpseg) + 2) + xmpseg
iptc = b"Photoshop 3.0\x008BIM\x04\x04\x00\x00\x00\x00\x00\x04IPTC"
app13 = b"\xff\xed" + struct.pack(">H", len(iptc) + 2) + iptc
open(f"{out}/src.jpg", "wb").write(j[:2] + app1x + app13 + app11 + j[2:])

b = io.BytesIO(); img.save(b, "PNG", exif=exif); p = b.getvalue()
itxt = b"XML:com.adobe.xmp\x00\x00\x00\x00\x00" + xmp
ins = crc_chunk(b"iTXt", itxt) + crc_chunk(b"caBX", TOKEN)
pos = 8 + 4 + 4 + 13 + 4
open(f"{out}/src.png", "wb").write(p[:pos] + ins + p[pos:])

b = io.BytesIO(); img.save(b, "WEBP", exif=exif, xmp=xmp, lossless=True); w = bytearray(b.getvalue())
chunk = b"C2PA" + struct.pack("<I", len(TOKEN)) + TOKEN + (b"\x00" if len(TOKEN) & 1 else b"")
w += chunk; w[4:8] = struct.pack("<I", len(w) - 8)
open(f"{out}/src.webp", "wb").write(bytes(w))
open(f"{out}/token.bin", "wb").write(TOKEN)

# ---- plain encoder outputs (what Android's Bitmap.compress would give us)
big = img.resize((W, H))
big.save(f"{out}/enc.jpg", "JPEG", quality=90)
big.save(f"{out}/enc.png", "PNG")
big.save(f"{out}/enc_lossy.webp", "WEBP", quality=90)
big.save(f"{out}/enc_lossless.webp", "WEBP", lossless=True)
big.convert("RGBA").save(f"{out}/enc_alpha.webp", "WEBP", quality=90)   # lossy + alpha -> already VP8X
print("fixtures ok", out)
