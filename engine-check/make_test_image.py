import numpy as np
from PIL import Image, ImageDraw, ImageFont, ImageFilter
rng = np.random.default_rng(7)
W,H = 1600,1200
img = Image.new("RGB",(W,H),(200,205,215))
d = ImageDraw.Draw(img)
# gradient sky
arr = np.zeros((H,W,3),np.float32)
yy = np.linspace(0,1,H)[:,None]
arr[...,0]=120+100*yy; arr[...,1]=160+60*yy; arr[...,2]=230-80*yy
img = Image.fromarray(arr.astype(np.uint8)); d = ImageDraw.Draw(img)
# shapes with hard edges
for _ in range(60):
    x,y = rng.integers(0,W),rng.integers(0,H); r = rng.integers(20,140)
    col = tuple(int(c) for c in rng.integers(0,255,3))
    if rng.random()<.5: d.ellipse([x-r,y-r,x+r,y+r],fill=col)
    else: d.rectangle([x-r,y-r//2,x+r,y+r//2],fill=col)
# fine lines / hatching
for i in range(0,300,6): d.line([(100+i,100),(100+i+80,500)],fill=(20,20,20),width=2)
for i in range(0,400,10): d.line([(900,700+i//2),(1500,700+i//2+ (i%20))],fill=(240,240,240),width=1)
# text at several sizes
try:
    for s,yp in [(70,820),(44,910),(28,970),(18,1010),(12,1040)]:
        f = ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf", s)
        d.text((80,yp),"Detail matters: sharp edges 0123456789",font=f,fill=(10,10,10))
except Exception as e: print("font",e)
# texture patch (fractal noise) like foliage / fabric
tex = np.zeros((300,400),np.float32)
for o in range(5):
    sz = 2**(o+2)
    n = rng.random((300//sz+2,400//sz+2)).astype(np.float32)
    n = np.array(Image.fromarray(n).resize((400,300),Image.BICUBIC))
    tex += n/(1.6**o)
tex = (tex-tex.min())/(tex.max()-tex.min())
tp = np.stack([60+120*tex,90+130*tex,40+70*tex],-1).astype(np.uint8)
img.paste(Image.fromarray(tp),(1100,100))
# camera-like: slight lens blur at full res, then area-downsample 4x
gt = img.filter(ImageFilter.GaussianBlur(0.7))
gt.save("/tmp/gt.png")
gt.resize((400,300),Image.BOX).save("/tmp/src.png")
print("ok")
