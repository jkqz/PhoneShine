import phoneshine.core.*;
import java.nio.file.*;
import java.util.*;

/** Streams an H.264 file and a sine tone with the real host code. Args: port code h264 fps out.log */
public class TestHost {
    static volatile boolean wantKey, on;
    public static void main(String[] a) throws Exception {
        byte[] h = Files.readAllBytes(Path.of(a[2]));
        int fps = Integer.parseInt(a[3]);
        List<Integer> cut = new ArrayList<>(); // access units start at an SPS, or at a slice without one before it
        boolean head = false;
        for (int i = 0; i + 4 < h.length; i++) if (h[i] == 0 && h[i + 1] == 0 && h[i + 2] == 1) {
            int t = h[i + 3] & 31, s = i > 0 && h[i - 1] == 0 ? i - 1 : i;
            if (t == 7) { cut.add(s); head = true; }
            else if (t == 1 || t == 5) { if (!head) cut.add(s); head = false; }
        }
        cut.add(h.length);
        HostServer[] s = new HostServer[1];
        s[0] = new HostServer(Integer.parseInt(a[0]), "Test phone", new HostServer.Listener() {
            public void onConnected(int f, int k, String ad) { System.out.println("connected " + f + " " + k); on = true; wantKey = true; }
            public void onDisconnected() { System.out.println("disconnected"); on = false; }
            public void onInput(Pad p) { System.out.println("input " + p.buttons + " " + p.lx + " " + p.touches + " " + p.x[0] + " " + p.y[0]); }
            public void onCommand(int c) { System.out.println("command " + c); }
            public void onKeyFrameWanted() { wantKey = true; System.out.println("key wanted"); }
            public void onBitrate(int k) { System.out.println("bitrate " + k); }
            public int inputMode() { return 2; }
            public boolean audioOn() { return true; }
        });
        s[0].setKey(Crypto.psk(Crypto.cleanCode(a[1])));
        s[0].setReady(true);
        s[0].start();
        Thread au = new Thread(() -> {
            Adpcm enc = new Adpcm();
            short[] pcm = new short[960];
            long t0 = System.nanoTime();
            for (long n = 0;; n++) {
                for (int i = 0; i < 480; i++) pcm[2 * i] = pcm[2 * i + 1] = (short) (12000 * Math.sin((n * 480 + i) * 2 * Math.PI * 440 / 48000));
                s[0].audio(enc.encode(pcm, 480));
                java.util.concurrent.locks.LockSupport.parkNanos(t0 + (n + 1) * 10000000 - System.nanoTime());
            }
        });
        au.setDaemon(true);
        au.start();
        long next = System.nanoTime();
        int i = 0;
        while (true) {
            if (on) {
                byte[] f = Arrays.copyOfRange(h, cut.get(i), cut.get(i + 1));
                boolean key = false;
                for (int k = 0; k < 6; k++) key |= f[k] == 1 && (f[k + 1] & 31) == 7;
                if (wantKey && !key) { // skip ahead to a key frame, as if the encoder made one now
                    i = (i + 1) % (cut.size() - 1);
                    continue;
                }
                wantKey = false;
                if (key) f = SpsPatcher.patch(f);
                s[0].video(f, f.length, key);
                i = (i + 1) % (cut.size() - 1);
            }
            next += 1000000000L / fps;
            java.util.concurrent.locks.LockSupport.parkNanos(next - System.nanoTime());
        }
    }
}
