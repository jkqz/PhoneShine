package phoneshine.core;

import java.util.ArrayList;
import java.util.List;

/** Turns the controller state into fingers on the phone's screen. Call step() at a steady rate. */
public final class TouchMapper {
    public static final int VIDEO_W = 960, VIDEO_H = 544;
    private float camX, camY;
    private boolean camDown;
    private final boolean[] accepted = new boolean[256];

    /**
     * @param controls also map sticks and buttons (touch mode); otherwise only the Vita's touchscreen
     * @param sw screen width and height in pixels, as currently rotated
     */
    public List<Pointer> step(Pad pad, Layout l, boolean controls, int sw, int sh, float dt) {
        List<Pointer> out = new ArrayList<>();
        if (controls) {
            float x = Pad.axis(pad.lx), y = Pad.axis(pad.ly);
            if (l.on[Layout.LSTICK] && (x != 0 || y != 0)) {
                float len = (float) Math.hypot(x, y);
                if (len > 1) { x /= len; y /= len; }
                // The finger lands in the middle first: games measure the push from where it landed.
                if (!stickDown) { stickDown = true; x = y = 0; }
                out.add(at(0, l.x[0] + x * l.reach * sh / sw, l.y[0] + y * l.reach));
            } else stickDown = false;

            x = Pad.axis(pad.rx); y = Pad.axis(pad.ry);
            if (l.on[Layout.RSTICK] && (x != 0 || y != 0)) {
                if (!camDown) { camDown = true; camX = l.x[1]; camY = l.y[1]; }
                else {
                    camX += x * Math.abs(x) * l.look * dt;
                    camY += y * Math.abs(y) * l.look * dt * sw / sh;
                }
                boolean out1 = Math.abs(camX - l.x[1]) > 0.2f || Math.abs(camY - l.y[1]) > 0.3f
                        || camX < 0.02f || camX > 0.98f || camY < 0.02f || camY > 0.98f;
                if (out1) camDown = false; // lift for one step, then start again from the middle
                else out.add(at(1, camX, camY));
            } else camDown = false;

            for (int b = 0; b < 16; b++) {
                int i = Layout.FIRST_BUTTON + b;
                if (l.on[i] && (pad.buttons >> b & 1) != 0) out.add(at(i, l.x[i], l.y[i]));
            }
        } else {
            camDown = stickDown = false;
        }

        // The phone's picture sits in the middle of the video with black bars around it.
        float scale = Math.min((float) VIDEO_W / sw, (float) VIDEO_H / sh);
        float w = sw * scale / VIDEO_W, h = sh * scale / VIDEO_H;
        boolean[] seen = new boolean[256];
        for (int i = 0; i < pad.touches && out.size() < 10; i++) {
            float x = (pad.x[i] - (1 - w) / 2) / w, y = (pad.y[i] - (1 - h) / 2) / h;
            int id = pad.id[i] & 255;
            boolean inside = x > -0.01f && x < 1.01f && y > -0.01f && y < 1.01f;
            seen[id] = accepted[id] || inside; // a drag may leave the picture, but must start in it
            if (seen[id]) out.add(at(32 + id, x, y));
        }
        System.arraycopy(seen, 0, accepted, 0, 256);
        while (out.size() > 10) out.remove(out.size() - 1);
        return out;
    }

    private boolean stickDown;

    private static Pointer at(int id, float x, float y) {
        return new Pointer(id, Math.max(0, Math.min(0.9999f, x)), Math.max(0, Math.min(0.9999f, y)));
    }
}
