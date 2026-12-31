package phoneshine.app;

import android.content.Context;
import android.hardware.input.InputManager;
import android.os.Binder;
import android.os.Parcel;
import android.os.SystemClock;
import android.system.Os;
import android.system.OsConstants;
import android.util.Log;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.MotionEvent;
import java.io.FileDescriptor;
import java.lang.reflect.Method;
import phoneshine.core.HidPad;
import phoneshine.core.PointerTracker;

/**
 * Runs as Android's "shell" user, started by Shizuku. That user may inject touches and create a virtual
 * game controller, which a normal app may not.
 */
public final class ShellService extends Binder {
    static final int TOUCH = 1, PAD = 2, KEY = 3, PAD_CLOSE = 4, DESTROY = 16777115; // the last one is Shizuku's
    private static final String TAG = "PhoneShine";
    private Object manager;
    private Method inject;
    private FileDescriptor uhid;
    private boolean uhidFailed;
    private long downTime;
    private final PointerTracker tracker = new PointerTracker(this::touch);

    public ShellService(Context c) { setup(c); }
    public ShellService() { setup(null); }

    private void setup(Context c) {
        try {
            if (c != null) manager = c.getSystemService(Context.INPUT_SERVICE);
            if (manager == null) manager = InputManager.class.getMethod("getInstance").invoke(null);
            inject = InputManager.class.getMethod("injectInputEvent", InputEvent.class, int.class);
        } catch (Exception e) {
            Log.w(TAG, "no InputManager, trying InputManagerGlobal", e);
            try {
                Class<?> g = Class.forName("android.hardware.input.InputManagerGlobal");
                manager = g.getMethod("getInstance").invoke(null);
                inject = g.getMethod("injectInputEvent", InputEvent.class, int.class);
            } catch (Exception e2) {
                Log.e(TAG, "cannot inject input", e2);
            }
        }
    }

    @Override protected synchronized boolean onTransact(int code, Parcel in, Parcel reply, int flags) {
        switch (code) {
            case TOUCH: {
                int n = Math.min(10, in.readInt());
                int[] id = new int[10];
                float[] x = new float[10], y = new float[10];
                for (int i = 0; i < n; i++) { id[i] = in.readInt(); x[i] = in.readFloat(); y[i] = in.readFloat(); }
                tracker.update(id, x, y, n);
                return true;
            }
            case PAD: pad(in.createByteArray()); return true;
            case PAD_CLOSE: closePad(); uhidFailed = false; return true;
            case KEY: key(in.readInt()); return true;
            case DESTROY: closePad(); System.exit(0); return true;
            default: return false;
        }
    }

    private void send(InputEvent e) {
        try { if (inject != null) inject.invoke(manager, e, 0); } catch (Exception x) { Log.w(TAG, "inject", x); }
    }

    private void touch(int action, int index, int[] ids, float[] x, float[] y, int n) {
        long now = SystemClock.uptimeMillis();
        if (action == MotionEvent.ACTION_DOWN) downTime = now;
        MotionEvent.PointerProperties[] pp = new MotionEvent.PointerProperties[n];
        MotionEvent.PointerCoords[] pc = new MotionEvent.PointerCoords[n];
        for (int i = 0; i < n; i++) {
            pp[i] = new MotionEvent.PointerProperties();
            pp[i].id = ids[i];
            pp[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
            pc[i] = new MotionEvent.PointerCoords();
            pc[i].x = x[i];
            pc[i].y = y[i];
            pc[i].pressure = 1;
            pc[i].size = 1;
        }
        MotionEvent e = MotionEvent.obtain(downTime, now, action | index << MotionEvent.ACTION_POINTER_INDEX_SHIFT, n, pp, pc,
                0, 0, 1, 1, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
        send(e);
        e.recycle();
    }

    private void key(int code) {
        long t = SystemClock.uptimeMillis();
        for (int a = 0; a < 2; a++)
            send(new KeyEvent(t, t, a, code, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD));
    }

    private void pad(byte[] report) {
        if (uhidFailed || report == null) return;
        try {
            if (uhid == null) {
                uhid = Os.open("/dev/uhid", OsConstants.O_RDWR, 0);
                byte[] c = HidPad.createEvent();
                Os.write(uhid, c, 0, c.length);
            }
            byte[] e = HidPad.inputEvent(report);
            Os.write(uhid, e, 0, e.length);
        } catch (Exception e) {
            Log.e(TAG, "virtual controller", e);
            closePad();
            uhidFailed = true;
        }
    }

    private void closePad() {
        if (uhid != null) try { Os.close(uhid); } catch (Exception ignored) { }
        uhid = null;
    }
}
