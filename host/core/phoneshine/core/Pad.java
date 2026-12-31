package phoneshine.core;

/** Full controller state of one moment. Button bits match vita/core/ps_proto.h. */
public final class Pad {
    public static final int CROSS = 1, CIRCLE = 1 << 1, SQUARE = 1 << 2, TRIANGLE = 1 << 3, L1 = 1 << 4, R1 = 1 << 5,
            L2 = 1 << 6, R2 = 1 << 7, L3 = 1 << 8, R3 = 1 << 9, SELECT = 1 << 10, START = 1 << 11,
            UP = 1 << 12, DOWN = 1 << 13, LEFT = 1 << 14, RIGHT = 1 << 15;
    public int buttons;
    public int lx = 128, ly = 128, rx = 128, ry = 128;
    public int touches;
    public final int[] id = new int[6];
    /** 0..1 across the video picture. */
    public final float[] x = new float[6], y = new float[6];

    /** Stick byte to -1..1 with a dead zone in the middle. */
    public static float axis(int v) {
        float f = (v - 128) / 127f, a = Math.abs(f), dead = 0.16f;
        if (a < dead) return 0;
        return Math.signum(f) * Math.min(1, (a - dead) / (1 - dead));
    }
}
