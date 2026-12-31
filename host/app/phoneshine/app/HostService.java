package phoneshine.app;

import android.Manifest;
import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import phoneshine.core.Crypto;
import phoneshine.core.HostServer;
import phoneshine.core.Pad;
import phoneshine.core.TouchMapper;

/** Runs while sharing is on: holds the screen capture and serves the Vita. */
public final class HostService extends Service implements HostServer.Listener {
    static final String START = "start", STOP = "stop", RESULT = "result", DATA = "data";
    static volatile HostService live;
    static volatile String status = "", problem;

    private final Handler main = new Handler(Looper.getMainLooper());
    private MediaProjection projection;
    private VirtualDisplay display;
    private HostServer server;
    private volatile Video video;
    private volatile Audio audio;
    // Encoders can take a while to start and stop; the network thread must not wait for them.
    private final ExecutorService media = Executors.newSingleThreadExecutor();
    private PowerManager.WakeLock wake;
    private WifiManager.WifiLock wifi;
    private WifiManager.MulticastLock multicast;

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        if (i == null || STOP.equals(i.getAction())) { stopSelf(); return START_NOT_STICKY; }
        if (live != null) return START_NOT_STICKY;
        Controls.init(this);
        startForeground(1, note("Waiting for your PS Vita"), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        try {
            Intent data = i.getParcelableExtra(DATA);
            projection = getSystemService(MediaProjectionManager.class).getMediaProjection(i.getIntExtra(RESULT, Activity.RESULT_CANCELED), data);
            projection.registerCallback(new MediaProjection.Callback() {
                @Override public void onStop() { stopSelf(); }
            }, main);
            // Android 14 and later allow one virtual display per permission, so it lives as long as sharing does.
            display = projection.createVirtualDisplay("PhoneShine", TouchMapper.VIDEO_W, TouchMapper.VIDEO_H, 160,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, null, null, main);
            server = new HostServer(HostServer.PORT, Build.MODEL.replaceAll("[^ -~]", ""), this);
            live = this;
            problem = null;
            loadKey();
            server.setReady(true);
            server.start();
        } catch (Exception e) {
            Log.e("PhoneShine", "start", e);
            problem = "Could not start: " + e.getMessage();
            stopSelf();
            return START_NOT_STICKY;
        }
        wake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "phoneshine:host");
        wake.acquire();
        WifiManager w = getApplicationContext().getSystemService(WifiManager.class);
        wifi = w.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "phoneshine");
        wifi.acquire();
        multicast = w.createMulticastLock("phoneshine");
        multicast.acquire();
        status("Waiting for your PS Vita");
        return START_NOT_STICKY;
    }

    void loadKey() {
        String code = Prefs.code(this);
        HostServer s = server;
        if (code == null || s == null) return;
        new Thread(() -> {
            try { s.setKey(Crypto.psk(code)); } catch (Exception e) { Log.e("PhoneShine", "key", e); }
        }).start();
    }

    private Notification note(String text) {
        NotificationManager m = getSystemService(NotificationManager.class);
        m.createNotificationChannel(new NotificationChannel("host", "Sharing", NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 1, new Intent(this, HostService.class).setAction(STOP), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, "host").setSmallIcon(R.drawable.icon_note).setContentTitle("PhoneShine is on")
                .setContentText(text).setContentIntent(open).setOngoing(true)
                .addAction(new Notification.Action.Builder(null, "Stop", stop).build()).build();
    }

    private void status(String s) {
        // Called from the network thread, which must not wait for Android.
        main.post(() -> {
            if (live == null) return;
            status = s;
            getSystemService(NotificationManager.class).notify(1, note(s));
            Controls.changed();
        });
    }

    @Override public void onConnected(int fps, int kbps, String address) {
        Controls.start();
        later(() -> openMedia(fps, kbps));
        status("PS Vita connected");
    }

    private void later(Runnable r) {
        try { media.execute(r); } catch (RejectedExecutionException e) { /* stopping, which closes everything itself */ }
    }

    private void openMedia(int fps, int kbps) {
        closeMedia();
        try {
            video = new Video(display, server, fps, kbps);
        } catch (Exception e) {
            Log.e("PhoneShine", "encoder", e);
            problem = "This phone's video encoder refused to start: " + e.getMessage();
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            try { audio = new Audio(projection, server); } catch (Exception e) { Log.e("PhoneShine", "audio", e); }
        }
        if (problem != null) Controls.changed();
    }

    private void closeMedia() {
        if (video != null) video.close();
        if (audio != null) audio.close();
        video = null;
        audio = null;
    }

    @Override public void onDisconnected() {
        Controls.stop();
        later(this::closeMedia);
        status("Waiting for your PS Vita");
    }
    @Override public void onInput(Pad p) { Controls.input(p); }
    @Override public void onCommand(int c) { Controls.command(c); }
    @Override public void onKeyFrameWanted() { Video v = video; if (v != null) v.keyFrame(); }
    @Override public void onBitrate(int k) { Video v = video; if (v != null) v.bitrate(k); }
    @Override public int inputMode() { return Controls.mode(); }
    @Override public boolean audioOn() { return audio != null; }

    @Override public void onDestroy() {
        live = null;
        status = "";
        HostServer s = server;
        VirtualDisplay d = display;
        MediaProjection p = projection;
        media.execute(() -> { // sending the goodbye is network work
            if (s != null) s.close();
            Controls.stop();
            closeMedia();
            if (d != null) d.release();
            if (p != null) p.stop();
        });
        media.shutdown();
        if (wake != null) wake.release();
        if (wifi != null) wifi.release();
        if (multicast != null) multicast.release();
        Controls.changed();
        super.onDestroy();
    }
}
