import com.sharpscale.engine.*;
import java.awt.image.BufferedImage;

public class EdgeCases {
    public static void main(String[] a) {
        int[][] sizes = {{1,1,8,8},{2,3,16,9},{5,5,40,40},{64,48,64,48},{200,100,50,25},{100,100,101,333}};
        for (int[] s : sizes) for (int alpha = 0; alpha < 2; alpha++) {
            final BufferedImage im = new BufferedImage(s[0], s[1], alpha == 1 ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
            for (int y = 0; y < s[1]; y++) for (int x = 0; x < s[0]; x++) {
                int v = ((x / 2 + y / 2) % 2 == 0) ? 230 : 25;
                int al = alpha == 1 ? ((x < s[0] / 2) ? 255 : 0) : 255;
                im.setRGB(x, y, (al << 24) | (v << 16) | (v << 8) | v);
            }
            final boolean hasA = alpha == 1;
            UpscaleEngine.PixelSource src = new UpscaleEngine.PixelSource() {
                public int width() { return im.getWidth(); } public int height() { return im.getHeight(); }
                public boolean hasAlpha() { return hasA; }
                public void getPixels(int[] d, int x, int y, int w, int h) { im.getRGB(x, y, w, h, d, 0, w); }
            };
            Params p = new Params(); p.denoise = 50; p.sharpness = 100; p.detail = 100; p.clarity = 100; p.grain = 50; p.tileSize = 64;
            final BufferedImage out = new BufferedImage(s[2], s[3], BufferedImage.TYPE_INT_ARGB);
            new UpscaleEngine(src, p, s[2], s[3]).run(new UpscaleEngine.TileSink() {
                public void write(int x, int y, int w, int h, int[] argb) { out.setRGB(x, y, w, h, argb, 0, w); }
            }, null);
            // alpha sanity: fully-transparent source half must stay transparent far from the boundary
            String note = "";
            if (hasA && s[0] >= 64) {
                int farA = (out.getRGB(out.getWidth() - 1, out.getHeight() / 2) >>> 24);
                int nearA = (out.getRGB(0, out.getHeight() / 2) >>> 24);
                note = " alpha(left)=" + nearA + " alpha(right)=" + farA;
            }
            System.out.println("ok " + s[0] + "x" + s[1] + " -> " + s[2] + "x" + s[3] + " alpha=" + hasA + note);
        }
        // cancellation
        try {
            final BufferedImage im = new BufferedImage(300, 300, BufferedImage.TYPE_INT_RGB);
            UpscaleEngine.PixelSource src = new UpscaleEngine.PixelSource() {
                public int width() { return 300; } public int height() { return 300; } public boolean hasAlpha() { return false; }
                public void getPixels(int[] d, int x, int y, int w, int h) { im.getRGB(x, y, w, h, d, 0, w); }
            };
            Params p = new Params(); p.tileSize = 64; p.threads = 2;
            new UpscaleEngine(src, p, 1200, 1200).run(new UpscaleEngine.TileSink() { public void write(int x, int y, int w, int h, int[] g) {} },
                new UpscaleEngine.Progress() { public boolean update(float f) { return f < 0.2f; } });
            System.out.println("FAIL: not cancelled");
        } catch (java.util.concurrent.CancellationException e) { System.out.println("cancel ok"); }
        // bad region
        try { new UpscaleEngine(new UpscaleEngine.PixelSource() {
                public int width() { return 4; } public int height() { return 4; } public boolean hasAlpha() { return false; }
                public void getPixels(int[] d, int x, int y, int w, int h) {} }, new Params(), 8, 8).renderRegion(4, 4, 8, 8);
            System.out.println("FAIL: bad region accepted"); } catch (IllegalArgumentException e) { System.out.println("bad region rejected ok"); }
    }
}
