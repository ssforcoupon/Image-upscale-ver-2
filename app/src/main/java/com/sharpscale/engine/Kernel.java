package com.sharpscale.engine;

/** Resampling kernels. {@code support} is the half-width in source pixels. */
public enum Kernel {
    /** Sharpest classic kernel. Slight ringing, which the halo control suppresses. */
    LANCZOS3("Lanczos-3 (sharpest)", 3),
    /** Catmull-Rom cubic. A touch softer than Lanczos, less ringing. */
    BICUBIC("Bicubic (balanced)", 2),
    /** Mitchell-Netravali (B=C=1/3). Softest, almost no ringing. */
    MITCHELL("Mitchell (smooth)", 2),
    /** Internal: used only to interpolate the anti-halo bounds. Not offered in the UI. */
    BILINEAR("Bilinear (internal)", 1);

    public final String label;
    public final int support;

    Kernel(String label, int support) {
        this.label = label;
        this.support = support;
    }

    public double eval(double x) {
        x = Math.abs(x);
        switch (this) {
            case LANCZOS3: {
                if (x >= 3.0) return 0.0;
                if (x < 1e-9) return 1.0;
                double px = Math.PI * x;
                return (Math.sin(px) / px) * (Math.sin(px / 3.0) / (px / 3.0));
            }
            case BICUBIC: {
                // Catmull-Rom (a = -0.5)
                if (x < 1.0) return 1.5 * x * x * x - 2.5 * x * x + 1.0;
                if (x < 2.0) return -0.5 * x * x * x + 2.5 * x * x - 4.0 * x + 2.0;
                return 0.0;
            }
            case BILINEAR:
                return x < 1.0 ? 1.0 - x : 0.0;
            default: {
                final double b = 1.0 / 3.0, c = 1.0 / 3.0;
                if (x < 1.0) {
                    return ((12 - 9 * b - 6 * c) * x * x * x + (-18 + 12 * b + 6 * c) * x * x + (6 - 2 * b)) / 6.0;
                }
                if (x < 2.0) {
                    return ((-b - 6 * c) * x * x * x + (6 * b + 30 * c) * x * x + (-12 * b - 48 * c) * x + (8 * b + 24 * c)) / 6.0;
                }
                return 0.0;
            }
        }
    }
}
