import com.sharpscale.engine.*;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;

/** JVM harness: runs the real engine on a PNG and writes variants for comparison. */
public class EngineCheck {
    static UpscaleEngine.PixelSource source(final BufferedImage img) {
        final int W = img.getWidth(), H = img.getHeight();
        final boolean a = img.getColorModel().hasAlpha();
        return new UpscaleEngine.PixelSource() {
            public int width() { return W; }
            public int height() { return H; }
            public boolean hasAlpha() { return a; }
            public void getPixels(int[] dst, int x, int y, int w, int h) { img.getRGB(x, y, w, h, dst, 0, w); }
        };
    }

    static BufferedImage render(BufferedImage in, Params p, int ow, int oh) {
        final BufferedImage out = new BufferedImage(ow, oh, BufferedImage.TYPE_INT_ARGB);
        new UpscaleEngine(source(in), p, ow, oh).run(new UpscaleEngine.TileSink() {
            public void write(int x, int y, int w, int h, int[] argb) { out.setRGB(x, y, w, h, argb, 0, w); }
        }, null);
        return out;
    }

    static Params plain(Kernel k) {
        Params p = new Params();
        p.kernel = k; p.denoise = 0; p.sharpness = 0; p.detail = 0; p.clarity = 0; p.grain = 0;
        return p;
    }

    public static void main(String[] a) throws Exception {
        BufferedImage in = ImageIO.read(new File(a[0]));
        File dir = new File(a[1]); dir.mkdirs();
        int scale = Integer.parseInt(a[2]);
        int ow = in.getWidth() * scale, oh = in.getHeight() * scale;

        long t0 = System.currentTimeMillis();
        ImageIO.write(render(in, plain(Kernel.BICUBIC), ow, oh), "png", new File(dir, "bicubic.png"));
        ImageIO.write(render(in, plain(Kernel.LANCZOS3), ow, oh), "png", new File(dir, "lanczos_plain.png"));
        Params def = new Params();
        ImageIO.write(render(in, def, ow, oh), "png", new File(dir, "default.png"));
        Params crisp = new Params(); crisp.sharpness = 70; crisp.detail = 40; crisp.clarity = 20; crisp.halo = 80; crisp.masking = 8;
        ImageIO.write(render(in, crisp, ow, oh), "png", new File(dir, "crisp.png"));
        Params nohalo = new Params(); nohalo.halo = 0; nohalo.sharpness = 70;
        ImageIO.write(render(in, nohalo, ow, oh), "png", new File(dir, "crisp_nohalo.png"));
        System.out.println("variants done in " + (System.currentTimeMillis() - t0) + " ms");

        // seam test: every stage on, tiny tiles vs one giant tile
        Params all = new Params(); all.denoise = 40; all.sharpness = 70; all.detail = 60; all.clarity = 40; all.grain = 10; all.halo = 70;
        Params small = all.copy(); small.tileSize = 64;
        Params big = all.copy(); big.tileSize = 8192; big.threads = 1;
        BufferedImage s = render(in, small, ow, oh), b = render(in, big, ow, oh);
        int maxDiff = 0; long bad = 0;
        for (int y = 0; y < oh; y++) for (int x = 0; x < ow; x++) {
            int p = s.getRGB(x, y), q = b.getRGB(x, y);
            for (int sh = 0; sh <= 16; sh += 8) {
                int d = Math.abs(((p >> sh) & 255) - ((q >> sh) & 255));
                if (d > maxDiff) maxDiff = d;
                if (d > 1) bad++;
            }
        }
        System.out.println("SEAM maxDiff=" + maxDiff + " channelsDiff>1: " + bad);
        ImageIO.write(b, "png", new File(dir, "all_stages.png"));

        // region API must equal the full render
        UpscaleEngine e = new UpscaleEngine(source(in), all, ow, oh);
        int rx = ow / 3, ry = oh / 4, rw = 200, rh = 150;
        int[] reg = e.renderRegion(rx, ry, rw, rh);
        int md = 0;
        for (int y = 0; y < rh; y++) for (int x = 0; x < rw; x++) {
            int p = reg[y * rw + x], q = b.getRGB(rx + x, ry + y);
            for (int sh = 0; sh <= 16; sh += 8) md = Math.max(md, Math.abs(((p >> sh) & 255) - ((q >> sh) & 255)));
        }
        System.out.println("REGION maxDiff=" + md);
    }
}
