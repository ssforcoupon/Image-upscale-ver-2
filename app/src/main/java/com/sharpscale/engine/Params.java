package com.sharpscale.engine;

/**
 * Every user-facing quality control of the engine. All sliders are 0..100 unless noted.
 * Plain mutable bean (think of it as a builder-less DTO); use {@link #copy()} before tweaking.
 */
public final class Params {
    /** Resampling kernel used for the actual size change. */
    public Kernel kernel = Kernel.LANCZOS3;

    /** Edge-preserving noise cleanup applied BEFORE upscaling, so noise is not enlarged. */
    public int denoise = 10;

    /** Edge sharpening strength (luminance only). */
    public int sharpness = 45;
    /** Sharpening radius in OUTPUT pixels. 0 = automatic (tracks the scale factor). */
    public float sharpRadius = 0f;
    /** Noise protection: sharpening ignores contrast differences below this level. */
    public int masking = 10;
    /** Halo / ringing control. 0 = off, 100 = strictest overshoot limit. */
    public int halo = 80;

    /** Fine texture boost (mid-frequency band, soft-limited). */
    public int detail = 30;
    /** Multiplier for the detail band size: 0.5 (finer) .. 2.0 (coarser). */
    public float detailScale = 1f;

    /** Local contrast ("punch") on mid-tones, large radius. */
    public int clarity = 15;

    /** Fine film grain re-added after sharpening so the result does not look plastic. */
    public int grain = 0;

    /** Output tile edge in pixels. Bounds working memory; does not change the result. */
    public int tileSize = 512;
    /** Worker threads for {@link UpscaleEngine#run}. */
    public int threads = Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() - 1));

    public Params copy() {
        Params c = new Params();
        c.kernel = kernel;
        c.denoise = denoise;
        c.sharpness = sharpness;
        c.sharpRadius = sharpRadius;
        c.masking = masking;
        c.halo = halo;
        c.detail = detail;
        c.detailScale = detailScale;
        c.clarity = clarity;
        c.grain = grain;
        c.tileSize = tileSize;
        c.threads = threads;
        return c;
    }
}
