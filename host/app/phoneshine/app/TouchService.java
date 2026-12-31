package phoneshine.app;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.accessibilityservice.GestureDescription.StrokeDescription;
import android.graphics.Path;
import android.os.Handler;
import android.os.HandlerThread;
import android.view.accessibility.AccessibilityEvent;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import phoneshine.core.Pointer;

/**
 * Touches without Shizuku. Android plays "gestures" one at a time, so held fingers are sent as a chain of very
 * short gestures, each continuing all the fingers of the one before.
 */
public final class TouchService extends AccessibilityService {
    static volatile TouchService live;
    private static final long STEP_MS = 10;

    private static final class Finger { StrokeDescription stroke; float x, y; }
    private final Map<Integer, Finger> down = new HashMap<>();
    private Map<Integer, float[]> wanted = new HashMap<>();
    private boolean busy;
    private HandlerThread thread;
    private Handler handler;

    @Override protected void onServiceConnected() {
        thread = new HandlerThread("phoneshine-touch", android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY);
        thread.start();
        handler = new Handler(thread.getLooper());
        live = this;
        Controls.changed();
    }

    @Override public boolean onUnbind(android.content.Intent i) {
        live = null;
        if (thread != null) thread.quitSafely();
        Controls.changed();
        return super.onUnbind(i);
    }
    @Override public void onAccessibilityEvent(AccessibilityEvent e) { }
    @Override public void onInterrupt() { }

    void update(List<Pointer> p, int w, int h) {
        Map<Integer, float[]> m = new HashMap<>();
        for (Pointer q : p) m.put(q.id, new float[] { q.x * w, q.y * h });
        handler.post(() -> { wanted = m; next(); });
    }

    private void next() {
        if (busy) return;
        boolean change = down.size() != wanted.size();
        for (Map.Entry<Integer, float[]> e : wanted.entrySet()) {
            Finger f = down.get(e.getKey());
            change |= f == null || f.x != e.getValue()[0] || f.y != e.getValue()[1];
        }
        if (!change) return;
        GestureDescription.Builder g = new GestureDescription.Builder();
        Map<Integer, Finger> after = new HashMap<>();
        for (Map.Entry<Integer, Finger> e : down.entrySet()) {
            Finger f = e.getValue();
            float[] to = wanted.get(e.getKey());
            Path path = new Path();
            path.moveTo(f.x, f.y);
            if (to != null) { f.x = to[0]; f.y = to[1]; after.put(e.getKey(), f); }
            path.lineTo(f.x, f.y);
            f.stroke = f.stroke.continueStroke(path, 0, STEP_MS, to != null);
            g.addStroke(f.stroke);
        }
        for (Map.Entry<Integer, float[]> e : wanted.entrySet()) {
            if (down.containsKey(e.getKey())) continue;
            Finger f = new Finger();
            f.x = e.getValue()[0];
            f.y = e.getValue()[1];
            Path path = new Path();
            path.moveTo(f.x, f.y);
            path.lineTo(f.x, f.y);
            f.stroke = new StrokeDescription(path, 0, STEP_MS, true);
            g.addStroke(f.stroke);
            after.put(e.getKey(), f);
        }
        down.clear();
        down.putAll(after);
        busy = true;
        boolean ok = dispatchGesture(g.build(), new GestureResultCallback() {
            @Override public void onCompleted(GestureDescription d) { busy = false; next(); }
            @Override public void onCancelled(GestureDescription d) { lost(); } // e.g. someone touched the phone itself
        }, handler);
        if (!ok) lost();
    }

    private void lost() {
        down.clear();
        handler.postDelayed(() -> { busy = false; next(); }, 50);
    }
}
