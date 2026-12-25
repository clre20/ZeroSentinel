package clre20.zeroSentinel.sim;

/** 原版的數學函式（sin / cos 用 65536 格查表，結果與客戶端完全相同） */
public final class SimMath {

    private static final float[] SIN = new float[65536];

    static {
        for (int i = 0; i < SIN.length; i++) {
            SIN[i] = (float) Math.sin(i / 10430.378350470453);
        }
    }

    private SimMath() {
    }

    public static float sin(double v) {
        return SIN[(int) ((long) (v * 10430.378350470453) & 65535L)];
    }

    public static float cos(double v) {
        return SIN[(int) ((long) (v * 10430.378350470453 + 16384.0) & 65535L)];
    }

    public static int floor(double v) {
        int i = (int) v;
        return v < i ? i - 1 : i;
    }

    public static float clamp(float v, float min, float max) {
        return v < min ? min : Math.min(v, max);
    }

    /** Mth.equal：差距小於 1.0E-5F */
    public static boolean equal(double a, double b) {
        return Math.abs(b - a) < 1.0E-5F;
    }
}
