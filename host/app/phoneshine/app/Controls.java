package phoneshine.app;

import android.accessibilityservice.AccessibilityService;
import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.graphics.Point;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.view.Display;
import android.view.KeyEvent;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.locks.LockSupport;
import phoneshine.core.HidPad;
import phoneshine.core.HostServer;
import phoneshine.core.Layout;
import phoneshine.core.Pad;
import phoneshine.core.Pointer;
import phoneshine.core.TouchMapper;
import rikka.shizuku.Shizuku;

/** Decides how the Vita's input reaches the phone, and delivers it. */
final class Controls {
    static final int NONE = 0, TOUCH = 1, GAMEPAD = 2;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static Context app;
    private static volatile IBinder shell;
    private static boolean binding;
    static volatile Runnable watcher;

    private static volatile Pad pad = new Pad();
    private static volatile Layout layout;
    private static volatile boolean gamepad;
    private static volatile Thread pump;

    static void init(Context c) {
        if (app != null) return;
        app = c.getApplicationContext();
        layout = Prefs.layout(app);
        gamepad = Prefs.gamepad(app);
        Shizuku.addBinderReceivedListenerSticky(() -> { bind(); changed(); });
        Shizuku.addBinderDeadListener(() -> { shell = null; binding = false; changed(); });
        Shizuku.addRequestPermissionResultListener((code, result) -> { bind(); changed(); });
    }

    static void changed() { Runnable w = watcher; if (w != null) MAIN.post(w); }
    static void reloadLayout() { layout = Prefs.layout(app); }

    static boolean shizukuInstalled() {
        try { app.getPackageManager().getPackageInfo("moe.shizuku.privileged.api", 0); return true; }
        catch (PackageManager.NameNotFoundException e) { return false; }
    }
    static boolean shizukuRunning() { return Shizuku.pingBinder(); }
    static boolean shellReady() { IBinder s = shell; return s != null && s.isBinderAlive(); }
    static boolean wantsGamepad() { return gamepad; }

    static void setGamepad(boolean on) {
        gamepad = on;
        Prefs.gamepad(app, on);
        changed();
    }

    static int mode() {
        if (shellReady()) return gamepad ? GAMEPAD : TOUCH;
        return TouchService.live != null ? TOUCH : NONE;
    }

    static void askShizuku() {
        if (!Shizuku.pingBinder()) return;
        try {
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) bind();
            else Shizuku.requestPermission(1);
        } catch (RuntimeException ignored) { }
    }

    private static final ServiceConnection CONNECTION = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName n, IBinder b) { shell = b; binding = false; changed(); }
        @Override public void onServiceDisconnected(ComponentName n) { shell = null; binding = false; changed(); }
    };

    private static void bind() {
        try {
            if (shellReady() || binding || !Shizuku.pingBinder()
                    || Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) return;
            binding = true;
            Shizuku.bindUserService(new Shizuku.UserServiceArgs(new ComponentName(app.getPackageName(), ShellService.class.getName()))
                    .daemon(false).processNameSuffix("input").version(BuildInfo.CODE), CONNECTION);
        } catch (RuntimeException e) {
            binding = false;
        }
    }

    // --- while a console is connected ---

    static void input(Pad p) { pad = p; Thread t = pump; if (t != null) LockSupport.unpark(t); }

    static void start() {
        stop();
        pad = new Pad();
        Thread t = new Thread(Controls::run, "phoneshine-input");
        t.setPriority(Thread.MAX_PRIORITY);
        pump = t;
        t.start();
    }

    static void stop() {
        Thread t = pump;
        pump = null;
        if (t == null) return;
        LockSupport.unpark(t);
        if (t != Thread.currentThread())
            try { t.join(500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    private static void run() {
        TouchMapper mapper = new TouchMapper();
        Display display = app.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
        Point size = new Point();
        long last = System.nanoTime(), sizeAt = 0;
        List<Pointer> sent = Collections.emptyList();
        byte[] sentPad = null;
        IBinder via = null;
        boolean padOpen = false;
        while (Thread.currentThread() == pump) {
            long now = System.nanoTime();
            if (now - sizeAt > 250000000L) { sizeAt = now; display.getRealSize(size); }
            float dt = Math.min(0.05f, (now - last) / 1e9f);
            last = now;
            IBinder s = shellReady() ? shell : null;
            if (s != via) { via = s; sent = Collections.emptyList(); sentPad = null; padOpen = false; }
            Pad p = pad;
            int mode = mode();
            List<Pointer> want = mapper.step(p, layout, mode == TOUCH, size.x, size.y, dt);
            if (!same(want, sent)) { touch(s, want, size); sent = want; }
            if (s != null && mode == GAMEPAD) {
                byte[] r = HidPad.report(p.buttons, p.lx, p.ly, p.rx, p.ry);
                if (!Arrays.equals(r, sentPad)) { sentPad = r; padOpen = true; shell(s, ShellService.PAD, d -> d.writeByteArray(r)); }
            } else if (padOpen && s != null) { // unplug, so that games go back to their touch controls
                padOpen = false;
                sentPad = null;
                shell(s, ShellService.PAD_CLOSE, d -> { });
            }
            LockSupport.parkNanos(8000000);
        }
        if (!sent.isEmpty()) touch(via, Collections.emptyList(), size);
        if (padOpen && via != null) shell(via, ShellService.PAD_CLOSE, d -> { });
    }

    private static boolean same(List<Pointer> a, List<Pointer> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            Pointer p = a.get(i), q = b.get(i);
            if (p.id != q.id || p.x != q.x || p.y != q.y) return false;
        }
        return true;
    }

    private static void touch(IBinder s, List<Pointer> p, Point size) {
        TouchService t = TouchService.live;
        if (s != null) shell(s, ShellService.TOUCH, d -> {
            d.writeInt(p.size());
            for (Pointer q : p) { d.writeInt(q.id); d.writeFloat(q.x * size.x); d.writeFloat(q.y * size.y); }
        });
        else if (t != null) t.update(p, size.x, size.y);
    }

    private interface Fill { void to(Parcel p); }
    private static void shell(IBinder s, int code, Fill f) {
        Parcel d = Parcel.obtain();
        try { f.to(d); s.transact(code, d, null, IBinder.FLAG_ONEWAY); }
        catch (android.os.RemoteException ignored) { }
        finally { d.recycle(); }
    }

    static void command(int c) {
        if (c == HostServer.CMD_SWITCH_INPUT) { if (shellReady()) setGamepad(!gamepad); return; }
        IBinder s = shellReady() ? shell : null;
        TouchService t = TouchService.live;
        int key = c == HostServer.CMD_BACK ? KeyEvent.KEYCODE_BACK : c == HostServer.CMD_HOME ? KeyEvent.KEYCODE_HOME
                : c == HostServer.CMD_RECENTS ? KeyEvent.KEYCODE_APP_SWITCH : 0;
        if (key == 0) return;
        if (s != null) shell(s, ShellService.KEY, d -> d.writeInt(key));
        else if (t != null) t.performGlobalAction(c == HostServer.CMD_BACK ? AccessibilityService.GLOBAL_ACTION_BACK
                : c == HostServer.CMD_HOME ? AccessibilityService.GLOBAL_ACTION_HOME : AccessibilityService.GLOBAL_ACTION_RECENTS);
    }
}
