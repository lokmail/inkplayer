package com.eric.inkplayer;

/** 暗部提亮曲线参数。算法与网页版一致：1024 点单调曲线表，亮部按“保护”逐渐回到原亮度。 */
public final class CurveParams {
    public static final int N = 1024;

    public String preset = "medium";
    public float lift = 0.06f;
    public float gamma = 0.28f;
    public float protect = 0.7f;
    public float knee = 0.6f;
    /** 0..100 */
    public int dither = 0;
    public boolean gray = true;

    public void applyPreset(String name) {
        switch (name) {
            case "off":
                lift = 0f; gamma = 1f; protect = 0f; knee = 0.6f; break;
            case "light":
                lift = 0.03f; gamma = 0.42f; protect = 0.7f; knee = 0.6f; break;
            case "medium":
                lift = 0.06f; gamma = 0.28f; protect = 0.7f; knee = 0.6f; break;
            case "strong":
                lift = 0.10f; gamma = 0.17f; protect = 0.7f; knee = 0.6f; break;
            default:
                return;
        }
        preset = name;
    }

    private double y0(double x) {
        return lift + (1.0 - lift) * Math.pow(Math.max(x, 0.0), gamma);
    }

    private double w(double x) {
        double t = Math.min(1.0, Math.max(0.0, (x - knee) / (1.0 - knee)));
        return t * t * (3.0 - 2.0 * t) * protect;
    }

    /** 返回 N 个点，横轴为原亮度 0..1，值为输出亮度 0..1，单调且终点为 1。 */
    public float[] buildLut() {
        double[] y = new double[N];
        y[0] = y0(0.0);
        for (int i = 0; i < N - 1; i++) {
            double a = i / (double) (N - 1);
            double b = (i + 1) / (double) (N - 1);
            double h = w((a + b) / 2.0);
            y[i + 1] = y[i] + (y0(b) - y0(a)) * (1.0 - h) + (b - a) * h;
        }
        double base = y[0];
        double span = y[N - 1] - base;
        double k = span > 1e-9 ? (1.0 - base) / span : 1.0;
        float[] out = new float[N];
        for (int i = 0; i < N; i++) {
            double v = base + (y[i] - base) * k;
            out[i] = (float) Math.min(1.0, Math.max(0.0, v));
        }
        return out;
    }

    public static byte[] toBytes(float[] lut) {
        byte[] b = new byte[lut.length];
        for (int i = 0; i < lut.length; i++) {
            b[i] = (byte) Math.round(lut[i] * 255f);
        }
        return b;
    }

    public static float eval(float[] lut, float x) {
        float f = Math.min(1f, Math.max(0f, x)) * (lut.length - 1);
        int i = Math.min(lut.length - 2, (int) Math.floor(f));
        float t = f - i;
        return lut[i] * (1f - t) + lut[i + 1] * t;
    }
}
