package phoneshine.core;

/** Where each Vita control lands on the phone's screen in touch mode. Positions are 0..1 of the landscape screen. */
public final class Layout {
    public static final int LSTICK = 0, RSTICK = 1, FIRST_BUTTON = 2;
    public static final String[] NAMES = { "Move", "Look", "\u2715", "\u25CB", "\u25A1", "\u25B3", "L1", "R1", "L2", "R2",
            "L3", "R3", "Sel", "Start", "\u2191", "\u2193", "\u2190", "\u2192" };
    public static final int COUNT = NAMES.length;
    public final boolean[] on = new boolean[COUNT];
    public final float[] x = new float[COUNT], y = new float[COUNT];
    /** Look speed: screen widths per second at full tilt. */
    public float look = 0.55f;
    /** How far the thumb moves from the middle of the move stick, in screen heights. */
    public float reach = 0.16f;

    /** Fits Roblox's default touch controls. */
    public static Layout roblox() {
        Layout l = new Layout();
        l.set(LSTICK, 0.15f, 0.72f);
        l.set(RSTICK, 0.66f, 0.42f);
        l.set(FIRST_BUTTON, 0.905f, 0.80f);     // cross: jump
        l.set(FIRST_BUTTON + 7, 0.50f, 0.42f);  // R2: tap the middle, which uses the held tool
        return l;
    }

    public void set(int i, float px, float py) {
        on[i] = true;
        x[i] = Math.max(0.01f, Math.min(0.99f, px));
        y[i] = Math.max(0.01f, Math.min(0.99f, py));
    }

    public String save() {
        StringBuilder s = new StringBuilder("v1;" + look + ";" + reach);
        for (int i = 0; i < COUNT; i++) if (on[i]) s.append(';').append(i).append(',').append(x[i]).append(',').append(y[i]);
        return s.toString();
    }

    public static Layout load(String s) {
        try {
            String[] p = s.split(";");
            if (!p[0].equals("v1")) return roblox();
            Layout l = new Layout();
            l.look = Math.max(0.1f, Math.min(2, Float.parseFloat(p[1])));
            l.reach = Math.max(0.05f, Math.min(0.4f, Float.parseFloat(p[2])));
            for (int k = 3; k < p.length; k++) {
                String[] q = p[k].split(",");
                l.set(Integer.parseInt(q[0]), Float.parseFloat(q[1]), Float.parseFloat(q[2]));
            }
            return l;
        } catch (RuntimeException e) {
            return roblox();
        }
    }
}
