import sys, io
from PIL import Image
d = sys.argv[1]
TOKEN = open(f"{d}/token.bin", "rb").read()
fails = 0
def check(name, cond, extra=""):
    global fails
    print(("  ok   " if cond else "  FAIL ") + name + (" " + extra if extra else ""))
    if not cond: fails += 1
import glob, os
for path in sorted(glob.glob(f"{d}/out_*")):
    base = os.path.basename(path); src = base.split("__")[0][4:]; enc = base.split("__")[1]
    print(base)
    data = open(path, "rb").read()
    im = Image.open(path); im.load()
    check("decodes", im.size == (640, 480), str(im.size))
    ex = im.getexif()
    sfmt = src.split("_")[1]; ofmt = enc.split(".")[-1]
    same_container = (sfmt == ofmt) or (sfmt == "jpg" and ofmt == "jpg")
    check("EXIF Make/Model kept", ex.get(0x010F) == "TestCam" and ex.get(0x0110) == "Model-X", str(dict(list(ex.items())[:3])))
    check("Orientation reset to 1", ex.get(0x0112, 1) == 1, str(ex.get(0x0112)))
    ifd = ex.get_ifd(0x8769)
    check("PixelX/YDimension updated", ifd.get(0xA002) == 640 and ifd.get(0xA003) == 480, f"{ifd.get(0xA002)}x{ifd.get(0xA003)}")
    gps = ex.get_ifd(0x8825)
    check("GPS kept", gps.get(1) == "N" and gps.get(3) == "E")
    check("XMP present", b"Test title" in data)
    xi = data.find(b"tiff:Orientation")
    check("XMP orientation=1", xi > 0 and data[xi:xi+22].replace(b"'", b'"').startswith(b'tiff:Orientation="1"'), data[xi:xi+24].decode("latin1") if xi > 0 else "")
    check("XMP PixelXDimension=640", b'exif:PixelXDimension="640"' in data)
    check("XMP PixelYDimension=480", b"<exif:PixelYDimension>480</exif:PixelYDimension>" in data)
    has_c2pa = TOKEN in data
    if same_container: check("Content Credentials copied byte-for-byte", has_c2pa)
    else: check("Content Credentials NOT copied across formats", not has_c2pa)
    if src.startswith("src_jpg") and enc.endswith(".jpg"): check("IPTC kept in JPEG", b"Photoshop 3.0" in data)
    if ofmt == "webp":
        riff = int.from_bytes(data[4:8], "little"); check("RIFF size consistent", riff == len(data) - 8, f"{riff} vs {len(data)-8}")
print("FAILS:", fails); sys.exit(1 if fails else 0)
