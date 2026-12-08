import numpy as np
from PIL import Image
gt = np.asarray(Image.open("/tmp/gt.png").convert("RGB"),np.float32)
def lum(a): return 0.2126*a[...,0]+0.7152*a[...,1]+0.0722*a[...,2]
def grad(a):
    y=lum(a); gx=np.abs(np.diff(y,axis=1))[:-1,:]; gy=np.abs(np.diff(y,axis=0))[:,:-1]; return np.hypot(gx,gy)
def psnr(a,b): m=((a-b)**2).mean(); return 10*np.log10(255**2/m)
g = grad(gt)
print("%-18s %7s %9s %9s %9s"%("variant","PSNR","sharp/GT","overshoot","maxErr"))
for n in ["bicubic","lanczos_plain","default","crisp","crisp_nohalo","all_stages"]:
    a = np.asarray(Image.open(f"/tmp/out/{n}.png").convert("RGB"),np.float32)
    gr = grad(a)
    # edge-only sharpness ratio: mean gradient on strong GT edges
    mask = g>40
    ratio = gr[mask].mean()/g[mask].mean()
    # overshoot: luminance beyond local GT range (5x5) by >8 levels, fraction of px
    from scipy.ndimage import maximum_filter, minimum_filter
    yl = lum(gt); ya=lum(a)
    hi = maximum_filter(yl,size=7); lo=minimum_filter(yl,size=7)
    over = ((ya>hi+8)|(ya<lo-8)).mean()*100
    print("%-18s %7.2f %9.3f %8.2f%% %9.0f"%(n,psnr(a,gt),ratio,over,np.abs(a-gt).max()))
