package com.sharpscale.engine;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Detail-preserving image upscaler. Pure Java, no Android dependencies, so it is unit-testable on a JVM.
 *
 * <p>Pipeline per output tile (every tile is computed independently with enough overlap margin
 * that tile borders are invisible):
 * <ol>
 *   <li>read the needed source window,</li>
 *   <li>optional edge-preserving denoise at SOURCE resolution (noise is not enlarged),</li>
 *   <li>separable Lanczos / bicubic / Mitchell resampling,</li>
 *   <li>luminance-only enhancement: clarity, detail, sharpness (all soft-limited),</li>
 *   <li>anti-halo clamp against the local min/max of the resampled image,</li>
 *   <li>optional grain, then ARGB packing.</li>
 * </ol>
 * Sharpening touches luminance only and the delta is added equally to R, G, B, so colours do not fringe.
 */
public final class UpscaleEngine {

    /** Random-access source image. Colours are NON-premultiplied ARGB, like Android's Bitmap.getPixels. */
    public interface PixelSource {
        int width();
        int height();
        boolean hasAlpha();
        void getPixels(int[] dst, int x, int y, int w, int h);
    }

    /** Receives finished tiles. Calls are serialised by the engine. */
    public interface TileSink {
        void write(int x, int y, int w, int h, int[] argb);
    }

    /** Called from worker threads. Return false to cancel. */
    public interface Progress {
        boolean update(float fraction);
    }

    private final PixelSource src;
    private final Params p;
    private final int outW, outH;

    // derived settings
    private final float sigmaS, sigmaD, sigmaC;
    private final float sharpAmt, detAmt, clarAmt, limitS, limitD, tol, maskThr, grainAmp;
    private final boolean haloActive;
    private final int margin;

    private final ThreadLocal<Workspace> workspaces = new ThreadLocal<Workspace>() {
        @Override protected Workspace initialValue() { return new Workspace(); }
    };

    public UpscaleEngine(PixelSource src, Params params, int outW, int outH) {
        if (outW < 1 || outH < 1) throw new IllegalArgumentException("bad output size");
        this.src = src;
        this.p = params.copy();
        this.outW = outW;
        this.outH = outH;

        double scale = Math.sqrt((double) outW * outH / ((double) src.width() * src.height()));
        float autoS = clamp((float) (0.4 * scale), 0.7f, 3.0f);
        sigmaS = p.sharpRadius > 0f ? clamp(p.sharpRadius, 0.3f, 6f) : autoS;
        sigmaD = clamp(2.2f * sigmaS * clamp(p.detailScale, 0.25f, 4f), 1.0f, 12f);
        sigmaC = clamp(0.004f * Math.max(outW, outH), 5f, 16f);

        sharpAmt = p.sharpness / 100f * 2.5f;
        detAmt = p.detail / 100f * 1.5f;
        clarAmt = p.clarity / 100f * 0.9f;
        float h01 = p.halo / 100f;
        limitS = lerp(120f, 25f, h01);
        limitD = Math.max(15f, limitS * 0.7f);
        tol = lerp(16f, 0f, h01);
        maskThr = p.masking / 100f * 12f;
        grainAmp = p.grain / 100f * 6f;
        haloActive = p.halo > 0;

        float m = 0f;
        if (clarAmt > 0) m += 3f * sigmaC;
        if (detAmt > 0) m += 3f * sigmaD;
        if (sharpAmt > 0) m += 3f * sigmaS;
        margin = (int) Math.ceil(m) + 2;
    }

    public int outputWidth() { return outW; }
    public int outputHeight() { return outH; }

    // ------------------------------------------------------------------ public API

    /** Renders the whole image tile by tile on a thread pool. Throws CancellationException if cancelled. */
    public void run(final TileSink sink, final Progress progress) {
        final int ts = Math.max(64, p.tileSize);
        final List<int[]> tiles = new ArrayList<int[]>();
        for (int y = 0; y < outH; y += ts) {
            for (int x = 0; x < outW; x += ts) {
                tiles.add(new int[]{x, y, Math.min(ts, outW - x), Math.min(ts, outH - y)});
            }
        }
        final int total = tiles.size();
        final AtomicBoolean cancel = new AtomicBoolean(false);
        final AtomicInteger done = new AtomicInteger(0);
        final Object lock = new Object();
        ExecutorService pool = Executors.newFixedThreadPool(Math.max(1, p.threads));
        List<Future<?>> futures = new ArrayList<Future<?>>();
        try {
            for (final int[] t : tiles) {
                futures.add(pool.submit(new Runnable() {
                    @Override public void run() {
                        if (cancel.get()) return;
                        int[] argb = renderRegion(t[0], t[1], t[2], t[3]);
                        synchronized (lock) {
                            if (cancel.get()) return;
                            sink.write(t[0], t[1], t[2], t[3], argb);
                        }
                        int d = done.incrementAndGet();
                        if (progress != null && !progress.update(d / (float) total)) cancel.set(true);
                    }
                }));
            }
            for (Future<?> f : futures) {
                try {
                    f.get();
                } catch (ExecutionException e) {
                    cancel.set(true);
                    Throwable c = e.getCause();
                    if (c instanceof RuntimeException) throw (RuntimeException) c;
                    if (c instanceof Error) throw (Error) c;
                    throw new RuntimeException(c);
                } catch (InterruptedException e) {
                    cancel.set(true);
                    Thread.currentThread().interrupt();
                    throw new CancellationException("interrupted");
                }
            }
        } finally {
            pool.shutdownNow();
        }
        if (cancel.get()) throw new CancellationException("cancelled");
    }

    /**
     * Renders any rectangle of the output image. The result is identical to what {@link #run}
     * would produce for those pixels, which is what makes the live preview trustworthy.
     */
    public int[] renderRegion(int x0, int y0, int w, int h) {
        if (x0 < 0 || y0 < 0 || x0 + w > outW || y0 + h > outH) throw new IllegalArgumentException("region outside image");
        final int srcW = src.width(), srcH = src.height();
        final boolean alpha = src.hasAlpha();

        int ex0 = Math.max(0, x0 - margin), ey0 = Math.max(0, y0 - margin);
        int ex1 = Math.min(outW, x0 + w + margin), ey1 = Math.min(outH, y0 + h + margin);
        final int ew = ex1 - ex0, eh = ey1 - ey0;

        Taps tx = new Taps(ex0, ex1, srcW, outW, p.kernel);
        Taps ty = new Taps(ey0, ey1, srcH, outH, p.kernel);

        int dn = p.denoise > 0 ? 2 : 0;
        int rx0 = Math.max(0, tx.minIdx - dn), rx1 = Math.min(srcW - 1, tx.maxIdx + dn);
        int ry0 = Math.max(0, ty.minIdx - dn), ry1 = Math.min(srcH - 1, ty.maxIdx + dn);
        int rw = rx1 - rx0 + 1, rh = ry1 - ry0 + 1;

        Workspace ws = workspaces.get();
        int slot = 0;

        // ---- 1. read source window into float planes (premultiplied when there is alpha)
        int[] px = new int[rw * rh];
        src.getPixels(px, rx0, ry0, rw, rh);
        float[] sR = ws.get(slot++, rw * rh), sG = ws.get(slot++, rw * rh), sB = ws.get(slot++, rw * rh);
        float[] sA = alpha ? ws.get(slot++, rw * rh) : null;
        for (int i = 0, n = rw * rh; i < n; i++) {
            int c = px[i];
            float r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
            if (alpha) {
                float a = (c >>> 24) & 255;
                float k = a / 255f;
                r *= k; g *= k; b *= k;
                sA[i] = a;
            }
            sR[i] = r; sG[i] = g; sB[i] = b;
        }
        px = null;

        // ---- 2. denoise at source resolution
        if (p.denoise > 0) {
            float[] dR = ws.get(slot++, rw * rh), dG = ws.get(slot++, rw * rh), dB = ws.get(slot++, rw * rh);
            float[] yb = ws.get(slot++, rw * rh);
            bilateral(sR, sG, sB, dR, dG, dB, yb, rw, rh, p.denoise / 100f);
            sR = dR; sG = dG; sB = dB;
        }

        // ---- 2b. anti-halo bounds: local min/max (3x3) of the SOURCE luminance, interpolated to output grid.
        //          Anything brighter/darker than the neighbouring source pixels is ringing/halo, not detail.
        float[] mnS = null, mxS = null;
        if (haloActive) {
            mnS = ws.get(slot++, rw * rh);
            mxS = ws.get(slot++, rw * rh);
            float[] ys = ws.get(slot++, rw * rh), yt = ws.get(slot++, rw * rh);
            for (int i = 0, n = rw * rh; i < n; i++) {
                float y = 0.2126f * sR[i] + 0.7152f * sG[i] + 0.0722f * sB[i];
                if (alpha) y = sA[i] > 0.5f ? Math.min(255f, y * 255f / sA[i]) : 0f;
                ys[i] = y;
            }
            minMax(ys, mnS, mxS, yt, rw, rh, 1);
        }

        // ---- 3. resample
        int sh = ty.maxIdx - ty.minIdx + 1;
        int rowStart = ty.minIdx - ry0;
        float[] hbuf = ws.get(slot++, sh * ew);
        float[] R = ws.get(slot++, ew * eh), G = ws.get(slot++, ew * eh), B = ws.get(slot++, ew * eh);
        float[] A = alpha ? ws.get(slot++, ew * eh) : null;
        resampleH(sR, rw, rowStart, sh, rx0, tx, hbuf);
        resampleV(hbuf, ew, ty.minIdx, ty, R);
        resampleH(sG, rw, rowStart, sh, rx0, tx, hbuf);
        resampleV(hbuf, ew, ty.minIdx, ty, G);
        resampleH(sB, rw, rowStart, sh, rx0, tx, hbuf);
        resampleV(hbuf, ew, ty.minIdx, ty, B);
        if (alpha) {
            resampleH(sA, rw, rowStart, sh, rx0, tx, hbuf);
            resampleV(hbuf, ew, ty.minIdx, ty, A);
            for (int i = 0, n = ew * eh; i < n; i++) {
                float a = clamp(A[i], 0f, 255f);
                A[i] = a;
                if (a > 0.5f) {
                    float inv = 255f / a;
                    R[i] = clamp(R[i] * inv, 0f, 255f);
                    G[i] = clamp(G[i] * inv, 0f, 255f);
                    B[i] = clamp(B[i] * inv, 0f, 255f);
                }
            }
        }

        float[] mnU = null, mxU = null;
        if (haloActive) {
            Taps lx = new Taps(ex0, ex1, srcW, outW, Kernel.BILINEAR);
            Taps ly = new Taps(ey0, ey1, srcH, outH, Kernel.BILINEAR);
            mnU = ws.get(slot++, ew * eh);
            mxU = ws.get(slot++, ew * eh);
            resampleH(mnS, rw, ly.minIdx - ry0, ly.maxIdx - ly.minIdx + 1, rx0, lx, hbuf);
            resampleV(hbuf, ew, ly.minIdx, ly, mnU);
            resampleH(mxS, rw, ly.minIdx - ry0, ly.maxIdx - ly.minIdx + 1, rx0, lx, hbuf);
            resampleV(hbuf, ew, ly.minIdx, ly, mxU);
        }

        // ---- 4/5/6. luminance enhancement, anti-halo, grain
        enhance(R, G, B, mnU, mxU, ew, eh, ex0, ey0, ws, slot);

        // ---- 7. pack the core region
        int[] out = new int[w * h];
        int ox = x0 - ex0, oy = y0 - ey0;
        for (int y = 0; y < h; y++) {
            int si = (oy + y) * ew + ox;
            int di = y * w;
            for (int x = 0; x < w; x++, si++, di++) {
                int r = toByte(R[si]), g = toByte(G[si]), b = toByte(B[si]);
                int a = alpha ? toByte(A[si]) : 255;
                out[di] = (a << 24) | (r << 16) | (g << 8) | b;
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ enhancement

    private void enhance(float[] R, float[] G, float[] B, float[] mn, float[] mx,
                         int w, int h, int ex0, int ey0, Workspace ws, int slot) {
        final boolean any = clarAmt > 0 || detAmt > 0 || sharpAmt > 0 || grainAmp > 0 || haloActive;
        if (!any) return;
        final int n = w * h;
        float[] Y0 = ws.get(slot++, n), Y = ws.get(slot++, n), bl = ws.get(slot++, n), tmp = ws.get(slot++, n);
        for (int i = 0; i < n; i++) {
            float y = 0.2126f * R[i] + 0.7152f * G[i] + 0.0722f * B[i];
            Y0[i] = y;
            Y[i] = y;
        }

        if (clarAmt > 0) {
            gaussian(Y, bl, tmp, w, h, sigmaC);
            for (int i = 0; i < n; i++) {
                float m = (Y[i] - 127.5f) / 127.5f;
                float wt = 1f - 0.8f * m * m; // favour mid-tones
                Y[i] += clarAmt * softClip(Y[i] - bl[i], 40f) * wt;
            }
        }

        if (detAmt > 0) {
            gaussian(Y, bl, tmp, w, h, sigmaD);
            for (int i = 0; i < n; i++) Y[i] += detAmt * softClip(Y[i] - bl[i], limitD);
        }

        if (sharpAmt > 0) {
            gaussian(Y, bl, tmp, w, h, sigmaS);
            for (int i = 0; i < n; i++) {
                float d = Y[i] - bl[i];
                if (d > maskThr) d -= maskThr; else if (d < -maskThr) d += maskThr; else d = 0f;
                Y[i] += sharpAmt * softClip(d, limitS);
            }
        }

        if (haloActive) {
            for (int i = 0; i < n; i++) {
                float lo = mn[i] - tol, hi = mx[i] + tol;
                float v = Y[i];
                Y[i] = v < lo ? lo : (v > hi ? hi : v);
            }
        }

        for (int y = 0; y < h; y++) {
            int gy = ey0 + y;
            for (int x = 0, i = y * w; x < w; x++, i++) {
                float dY = Y[i] - Y0[i];
                if (grainAmp > 0f) {
                    float m = (Y[i] - 127.5f) / 127.5f;
                    float wt = 1f - 0.7f * m * m;
                    int gx = ex0 + x;
                    float nz = 0.5f * (noise(gx, gy) + noise(gy + 17, gx + 31));
                    dY += grainAmp * wt * nz;
                }
                R[i] = clamp(R[i] + dY, 0f, 255f);
                G[i] = clamp(G[i] + dY, 0f, 255f);
                B[i] = clamp(B[i] + dY, 0f, 255f);
            }
        }
    }

    /** Smooth saturating curve: ~identity for |d| << k, tends to +-k for large |d|. (Pade tanh approximation.) */
    private static float softClip(float d, float k) {
        float x = d / k;
        if (x >= 3f) return k;
        if (x <= -3f) return -k;
        float x2 = x * x;
        return k * x * (27f + x2) / (27f + 9f * x2);
    }

    /** Deterministic hash noise in [-1, 1], independent of tiling (depends only on absolute pixel coords). */
    private static float noise(int x, int y) {
        int h = x * 0x1B873593 ^ y * 0x85EBCA6B;
        h ^= h >>> 16;
        h *= 0x7FEB352D;
        h ^= h >>> 15;
        h *= 0x846CA68B;
        h ^= h >>> 16;
        return ((h >>> 8) & 0xFFFF) / 32767.5f - 1f;
    }

    // ------------------------------------------------------------------ filters

    /** Gaussian approximation: three successive box blurs with edge clamping. {@code dst} gets the result. */
    private static void gaussian(float[] src, float[] dst, float[] tmp, int w, int h, float sigma) {
        int[] radii = boxRadii(sigma, 3);
        boxBlur(src, dst, tmp, w, h, radii[0]);
        boxBlur(dst, dst, tmp, w, h, radii[1]);
        boxBlur(dst, dst, tmp, w, h, radii[2]);
    }

    private static int[] boxRadii(float sigma, int passes) {
        double wIdeal = Math.sqrt(12.0 * sigma * sigma / passes + 1.0);
        int wl = (int) Math.floor(wIdeal);
        if (wl % 2 == 0) wl--;
        int wu = wl + 2;
        double mIdeal = (12.0 * sigma * sigma - passes * wl * wl - 4.0 * passes * wl - 3.0 * passes) / (-4.0 * wl - 4.0);
        int m = (int) Math.round(mIdeal);
        int[] r = new int[passes];
        for (int i = 0; i < passes; i++) r[i] = ((i < m ? wl : wu) - 1) / 2;
        return r;
    }

    private static void boxBlur(float[] in, float[] out, float[] tmp, int w, int h, int r) {
        if (r <= 0) {
            if (in != out) System.arraycopy(in, 0, out, 0, w * h);
            return;
        }
        boxH(in, tmp, w, h, Math.min(r, Math.max(0, (w - 1) / 2)));
        boxV(tmp, out, w, h, Math.min(r, Math.max(0, (h - 1) / 2)));
    }

    private static void boxH(float[] in, float[] out, int w, int h, int r) {
        if (r <= 0) { System.arraycopy(in, 0, out, 0, w * h); return; }
        final float inv = 1f / (2 * r + 1);
        for (int y = 0; y < h; y++) {
            int row = y * w;
            float acc = r * in[row];
            for (int k = 0; k <= r; k++) acc += in[row + Math.min(k, w - 1)];
            for (int x = 0; x < w; x++) {
                out[row + x] = acc * inv;
                int add = Math.min(x + r + 1, w - 1), rem = Math.max(x - r, 0);
                acc += in[row + add] - in[row + rem];
            }
        }
    }

    private static void boxV(float[] in, float[] out, int w, int h, int r) {
        if (r <= 0) { System.arraycopy(in, 0, out, 0, w * h); return; }
        final float inv = 1f / (2 * r + 1);
        float[] acc = new float[w];
        for (int x = 0; x < w; x++) acc[x] = r * in[x];
        for (int k = 0; k <= r; k++) {
            int row = Math.min(k, h - 1) * w;
            for (int x = 0; x < w; x++) acc[x] += in[row + x];
        }
        for (int y = 0; y < h; y++) {
            int o = y * w;
            for (int x = 0; x < w; x++) out[o + x] = acc[x] * inv;
            int add = Math.min(y + r + 1, h - 1) * w, rem = Math.max(y - r, 0) * w;
            for (int x = 0; x < w; x++) acc[x] += in[add + x] - in[rem + x];
        }
    }

    /** Separable min/max filter of radius r (square window). */
    private static void minMax(float[] in, float[] mn, float[] mx, float[] tmp, int w, int h, int r) {
        filter1D(in, tmp, w, h, r, true, false);
        filter1D(tmp, mn, w, h, r, false, false);
        filter1D(in, tmp, w, h, r, true, true);
        filter1D(tmp, mx, w, h, r, false, true);
    }

    private static void filter1D(float[] in, float[] out, int w, int h, int r, boolean horizontal, boolean max) {
        if (horizontal) {
            for (int y = 0; y < h; y++) {
                int row = y * w;
                for (int x = 0; x < w; x++) {
                    int lo = Math.max(0, x - r), hi = Math.min(w - 1, x + r);
                    float v = in[row + lo];
                    if (max) { for (int k = lo + 1; k <= hi; k++) if (in[row + k] > v) v = in[row + k]; }
                    else { for (int k = lo + 1; k <= hi; k++) if (in[row + k] < v) v = in[row + k]; }
                    out[row + x] = v;
                }
            }
        } else {
            for (int y = 0; y < h; y++) {
                int lo = Math.max(0, y - r), hi = Math.min(h - 1, y + r);
                int o = y * w;
                System.arraycopy(in, lo * w, out, o, w);
                for (int k = lo + 1; k <= hi; k++) {
                    int s = k * w;
                    if (max) { for (int x = 0; x < w; x++) if (in[s + x] > out[o + x]) out[o + x] = in[s + x]; }
                    else { for (int x = 0; x < w; x++) if (in[s + x] < out[o + x]) out[o + x] = in[s + x]; }
                }
            }
        }
    }

    /** 5x5 luminance-guided bilateral filter. Removes noise but keeps edges because weights fall off with luma difference. */
    private static void bilateral(float[] iR, float[] iG, float[] iB, float[] oR, float[] oG, float[] oB,
                                  float[] Y, int w, int h, float s) {
        final float sigR = 3f + 40f * s;
        final float maxD = 3f * sigR;
        final int LUT = 512;
        final float lutScale = (LUT - 1) / maxD;
        float[] lut = new float[LUT];
        for (int i = 0; i < LUT; i++) {
            float d = i / lutScale;
            lut[i] = (float) Math.exp(-d * d / (2f * sigR * sigR));
        }
        float[] sp = new float[25];
        for (int dy = -2; dy <= 2; dy++)
            for (int dx = -2; dx <= 2; dx++)
                sp[(dy + 2) * 5 + dx + 2] = (float) Math.exp(-(dx * dx + dy * dy) / (2.0 * 1.2 * 1.2));
        for (int i = 0, n = w * h; i < n; i++) Y[i] = 0.2126f * iR[i] + 0.7152f * iG[i] + 0.0722f * iB[i];

        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int ci = y * w + x;
                float yc = Y[ci];
                float sw = 0, sr = 0, sg = 0, sb = 0;
                for (int dy = -2; dy <= 2; dy++) {
                    int yy = y + dy; yy = yy < 0 ? 0 : (yy >= h ? h - 1 : yy);
                    for (int dx = -2; dx <= 2; dx++) {
                        int xx = x + dx; xx = xx < 0 ? 0 : (xx >= w ? w - 1 : xx);
                        int ni = yy * w + xx;
                        float d = Math.abs(Y[ni] - yc);
                        if (d >= maxD) continue;
                        float wt = sp[(dy + 2) * 5 + dx + 2] * lut[(int) (d * lutScale)];
                        sw += wt;
                        sr += wt * iR[ni]; sg += wt * iG[ni]; sb += wt * iB[ni];
                    }
                }
                float inv = 1f / sw; // centre weight is 1, so sw >= 1
                oR[ci] = sr * inv; oG[ci] = sg * inv; oB[ci] = sb * inv;
            }
        }
    }

    // ------------------------------------------------------------------ resampling

    /** Filter taps for one axis over the output range [o0, o1). Indices are clamped to the source (edge replicate). */
    private static final class Taps {
        final int count, n;
        final int[] idx;
        final float[] w;
        int minIdx = Integer.MAX_VALUE, maxIdx = Integer.MIN_VALUE;

        Taps(int o0, int o1, int srcN, int outN, Kernel k) {
            count = o1 - o0;
            double scale = (double) outN / srcN;
            double fs = Math.max(1.0, 1.0 / scale);           // widen kernel when downscaling (anti-alias)
            double support = k.support * fs;
            n = (int) Math.ceil(support * 2) + 1;
            idx = new int[count * n];
            w = new float[count * n];
            for (int i = 0; i < count; i++) {
                double c = (o0 + i + 0.5) / scale - 0.5;       // centre in source coordinates
                int first = (int) Math.floor(c - support) + 1;
                int base = i * n;
                double sum = 0;
                for (int j = 0; j < n; j++) {
                    int s = first + j;
                    double wt = k.eval((s - c) / fs);
                    w[base + j] = (float) wt;
                    sum += wt;
                    int cl = s < 0 ? 0 : (s >= srcN ? srcN - 1 : s);
                    idx[base + j] = cl;
                    if (cl < minIdx) minIdx = cl;
                    if (cl > maxIdx) maxIdx = cl;
                }
                float inv = (float) (1.0 / sum);
                for (int j = 0; j < n; j++) w[base + j] *= inv;
            }
        }
    }

    /** in: source plane (width inW). Produces rows x t.count floats. colOffset = x of the plane's column 0 in source space. */
    private static void resampleH(float[] in, int inW, int rowStart, int rows, int colOffset, Taps t, float[] out) {
        final int ew = t.count, n = t.n;
        for (int r = 0; r < rows; r++) {
            int base = (rowStart + r) * inW - colOffset;
            int ob = r * ew;
            for (int i = 0; i < ew; i++) {
                int k = i * n;
                float s = 0f;
                for (int j = 0; j < n; j++) s += t.w[k + j] * in[base + t.idx[k + j]];
                out[ob + i] = s;
            }
        }
    }

    /** in: rows of width ew whose row 0 is source row rowOffset. */
    private static void resampleV(float[] in, int ew, int rowOffset, Taps t, float[] out) {
        final int eh = t.count, n = t.n;
        for (int i = 0; i < eh; i++) {
            int ob = i * ew;
            int k = i * n;
            java.util.Arrays.fill(out, ob, ob + ew, 0f);
            for (int j = 0; j < n; j++) {
                float wt = t.w[k + j];
                if (wt == 0f) continue;
                int rb = (t.idx[k + j] - rowOffset) * ew;
                for (int x = 0; x < ew; x++) out[ob + x] += wt * in[rb + x];
            }
        }
    }

    // ------------------------------------------------------------------ helpers

    private static final class Workspace {
        private final float[][] bufs = new float[40][];
        float[] get(int slot, int n) {
            float[] b = bufs[slot];
            if (b == null || b.length < n) { b = new float[n]; bufs[slot] = b; }
            return b;
        }
    }

    private static int toByte(float v) {
        int i = (int) (v + 0.5f);
        return i < 0 ? 0 : (i > 255 ? 255 : i);
    }

    private static float clamp(float v, float lo, float hi) { return v < lo ? lo : (v > hi ? hi : v); }
    private static float lerp(float a, float b, float t) { return a + (b - a) * t; }
}
