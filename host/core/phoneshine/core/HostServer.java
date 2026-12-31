package phoneshine.core;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.net.SocketTimeoutException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.concurrent.locks.LockSupport;

/** The phone's side of docs/PROTOCOL.md. One console at a time. */
public final class HostServer {
    public static final int PORT = 47800, FRAG = 1300, MAX_FRAME = 384 * 1024, AUDIO_SAMPLES = 480;
    public static final int CMD_BACK = 1, CMD_HOME = 2, CMD_RECENTS = 3, CMD_SWITCH_INPUT = 4;
    private static final int ERR_KEY = 1, ERR_NOT_STARTED = 2, ERR_BUSY = 3;
    private static final byte[] MAGIC = { 'P', 'S', 'H', '1' };
    private static final int RING = 4096;

    /** Called on the network thread. */
    public interface Listener {
        void onConnected(int fps, int kbps, String address);
        void onDisconnected();
        void onInput(Pad pad);
        void onCommand(int cmd);
        void onKeyFrameWanted();
        void onBitrate(int kbps);
        /** 0 none, 1 touch, 2 gamepad. */
        int inputMode();
        boolean audioOn();
    }

    private static final class Session {
        byte[] nc, nh, accept;
        Crypto.Box tx, rx;
        SocketAddress addr;
        int fps, kbps;
        long highest, window; // replay protection
    }

    private final Listener listener;
    private final String name;
    private final DatagramSocket socket;
    private final SecureRandom random = new SecureRandom();
    private final byte[][] ring = new byte[RING][];
    private final int[] ringFrame = new int[RING];
    private final int[] ringIdx = new int[RING];
    private int ringPos;
    private volatile byte[] psk;
    private volatile boolean ready, closed;
    private volatile Session live;
    private Session pending;
    private volatile int frameNo, audioSeq;
    private int inputSeq, lastCmd;
    private int kbps, target;
    private long lastRx, lastStatus, lastLoss, lastRaise, lastKey;
    private Thread thread;

    public HostServer(int port, String name, Listener listener) throws java.io.IOException {
        this.listener = listener;
        this.name = name;
        socket = new DatagramSocket(null);
        socket.setBroadcast(true);
        socket.bind(new InetSocketAddress(port));
        socket.setSoTimeout(100);
        try { socket.setSendBufferSize(1 << 20); socket.setTrafficClass(0xb8); } catch (java.net.SocketException ignored) { }
    }

    public void setKey(byte[] psk) { this.psk = psk; }
    /** Whether the screen is being captured, so a console may connect. */
    public void setReady(boolean r) { ready = r; }
    public boolean connected() { return live != null; }

    public void start() {
        thread = new Thread(this::run, "phoneshine-net");
        thread.setPriority(Thread.MAX_PRIORITY);
        thread.start();
    }

    public void close() {
        Session s = live;
        if (s != null) for (int i = 0; i < 3; i++) send(s, new byte[] { 5 }, 1);
        closed = true;
        socket.close();
        if (thread != null && thread != Thread.currentThread())
            try { thread.join(1000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    private static long now() { return System.nanoTime() / 1000000; }

    private void run() {
        byte[] buf = new byte[2048];
        DatagramPacket p = new DatagramPacket(buf, buf.length);
        while (!closed) {
            try {
                p.setLength(buf.length);
                socket.receive(p);
                handle(buf, p.getLength(), p.getSocketAddress());
            } catch (SocketTimeoutException e) {
                // fall through to the timers
            } catch (Exception e) {
                if (closed) break;
                LockSupport.parkNanos(5000000);
            }
            timers();
        }
        if (live != null) drop();
    }

    private void timers() {
        Session s = live;
        if (s == null) return;
        long t = now();
        if (t - lastRx > 5000) { drop(); return; }
        if (t - lastStatus > 500) {
            lastStatus = t;
            send(s, new byte[] { 4, (byte) listener.inputMode(), (byte) (listener.audioOn() ? 1 : 0) }, 3);
        }
    }

    private void drop() {
        live = null;
        listener.onDisconnected();
    }

    private void raw(byte[] b, SocketAddress to) {
        try { socket.send(new DatagramPacket(b, b.length, to)); } catch (Exception ignored) { }
    }

    private byte[] send(Session s, byte[] m, int n) {
        try {
            byte[] b = s.tx.seal(m, n);
            raw(b, s.addr);
            return b;
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean magic(byte[] b) {
        for (int i = 0; i < 4; i++) if (b[i] != MAGIC[i]) return false;
        return true;
    }

    private void handle(byte[] b, int n, SocketAddress from) throws Exception {
        if (n >= 13 && magic(b)) {
            if (b[4] == 'D' && n == 13) {
                byte[] nm = name.getBytes("US-ASCII");
                int l = Math.min(32, nm.length);
                byte[] r = Arrays.copyOf(b, 14 + l);
                r[4] = 'H';
                r[13] = (byte) l;
                System.arraycopy(nm, 0, r, 14, l);
                raw(r, from);
            } else if (b[4] == 'C' && n == 48) connect(b, from);
            return;
        }
        if (n < 26 || b[0] != 'S') return;
        Session s = live;
        if (pending != null) {
            byte[] m = pending.rx.open(b, n);
            if (m != null) { // the console holds the new keys, so the old session is over
                if (live != null) drop();
                s = pending;
                pending = null;
                s.addr = from;
                begin(s);
                fresh(s, Wire.r64(b, 1));
                message(s, m);
                return;
            }
        }
        if (s == null) return;
        byte[] m = s.rx.open(b, n);
        if (m == null || !fresh(s, Wire.r64(b, 1))) return;
        s.addr = from;
        message(s, m);
    }

    private static boolean fresh(Session s, long ctr) {
        if (ctr > s.highest) {
            long d = ctr - s.highest;
            s.window = d >= 64 ? 1 : s.window << d | 1;
            s.highest = ctr;
            return true;
        }
        long d = s.highest - ctr;
        if (d >= 64 || (s.window >> d & 1) != 0) return false;
        s.window |= 1L << d;
        return true;
    }

    private void refuse(byte[] b, SocketAddress to, int code) {
        byte[] r = Arrays.copyOf(b, 14);
        r[4] = 'E';
        r[13] = (byte) code;
        raw(r, to);
    }

    private void connect(byte[] b, SocketAddress from) throws Exception {
        byte[] key = psk;
        if (key == null || !MessageDigest.isEqual(Arrays.copyOf(Crypto.mac(key, b, 32), 16), Arrays.copyOfRange(b, 32, 48))) {
            refuse(b, from, ERR_KEY);
            return;
        }
        if (!ready) { refuse(b, from, ERR_NOT_STARTED); return; }
        byte[] nc = Arrays.copyOfRange(b, 13, 29);
        if (pending != null && Arrays.equals(pending.nc, nc)) { raw(pending.accept, from); return; }
        if (live != null && Arrays.equals(live.nc, nc)) return;
        Session s = new Session();
        s.nc = nc;
        s.nh = new byte[16];
        random.nextBytes(s.nh);
        s.addr = from;
        s.fps = Math.max(15, Math.min(60, Wire.r8(b, 29)));
        s.kbps = Math.max(1000, Math.min(15000, Wire.r16(b, 30)));
        s.rx = new Crypto.Box(Crypto.sessionKey(key, "psh1 c2h", nc, s.nh));
        s.tx = new Crypto.Box(Crypto.sessionKey(key, "psh1 h2c", nc, s.nh));
        byte[] a = Arrays.copyOf(b, 45);
        a[4] = 'A';
        System.arraycopy(s.nh, 0, a, 29, 16);
        byte[] tag = Crypto.mac(key, a, 45);
        a = Arrays.copyOf(a, 61);
        System.arraycopy(tag, 0, a, 45, 16);
        s.accept = a;
        pending = s;
        raw(a, from);
    }

    private void begin(Session s) {
        lastRx = lastRaise = now();
        lastStatus = lastLoss = lastKey = 0;
        inputSeq = lastCmd = 0;
        kbps = target = s.kbps;
        synchronized (ring) { Arrays.fill(ring, null); }
        live = s;
        listener.onConnected(s.fps, s.kbps, String.valueOf(s.addr));
    }

    private void message(Session s, byte[] m) {
        lastRx = now();
        switch (m[0]) {
            case 16: input(m); break;
            case 17: resend(s, m); break;
            case 18:
                if (now() - lastKey > 250) { lastKey = now(); listener.onKeyFrameWanted(); }
                break;
            case 19:
                if (m.length < 7) break;
                byte[] pong = Arrays.copyOf(m, 5);
                pong[0] = 3;
                send(s, pong, 5);
                adapt(Wire.r16(m, 5));
                break;
            case 20:
                if (m.length < 6 || Wire.r32(m, 2) == lastCmd) break;
                lastCmd = Wire.r32(m, 2);
                listener.onCommand(m[1]);
                break;
            case 21: drop(); break;
            default:
        }
    }

    /** Lower the bitrate when frames are lost, and climb back slowly. */
    private void adapt(int lost) {
        long t = now();
        int want = kbps;
        if (lost > 0) {
            if (t - lastLoss > 1000) want = Math.max(Math.min(1000, target), kbps * 7 / 10);
            lastLoss = lastRaise = t;
        } else if (kbps < target && t - lastRaise > 4000) {
            lastRaise = t;
            want = Math.min(target, kbps * 11 / 10 + 50);
        }
        if (want != kbps) listener.onBitrate(kbps = want);
    }

    private void input(byte[] m) {
        if (m.length < 14) return;
        int seq = Wire.r32(m, 1), n = m[13];
        if (seq - inputSeq <= 0 || n < 0 || n > 6 || m.length < 14 + 5 * n) return;
        inputSeq = seq;
        Pad p = new Pad();
        p.buttons = Wire.r32(m, 5);
        p.lx = Wire.r8(m, 9); p.ly = Wire.r8(m, 10); p.rx = Wire.r8(m, 11); p.ry = Wire.r8(m, 12);
        p.touches = n;
        for (int i = 0; i < n; i++) {
            p.id[i] = Wire.r8(m, 14 + 5 * i);
            p.x[i] = Wire.r16(m, 15 + 5 * i) / 65535f;
            p.y[i] = Wire.r16(m, 17 + 5 * i) / 65535f;
        }
        listener.onInput(p);
    }

    private void resend(Session s, byte[] m) {
        if (m.length < 6) return;
        int frame = Wire.r32(m, 1), n = Math.min(Wire.r8(m, 5), (m.length - 6) / 2);
        synchronized (ring) {
            int budget = 64;
            for (int k = 1; k <= RING && budget > 0; k++) {
                int i = ringPos - k & RING - 1;
                if (ring[i] == null || ringFrame[i] - frame < 0) break;
                if (ringFrame[i] != frame) continue;
                boolean want = m[5] == 0;
                for (int j = 0; j < n && !want; j++) want = Wire.r16(m, 6 + 2 * j) == ringIdx[i];
                if (want) { raw(ring[i], s.addr); budget--; }
            }
        }
    }

    /** Send one access unit. Call from one thread only. False if it was not sent, so the next must be a key frame. */
    public boolean video(byte[] au, int len, boolean key) {
        Session s = live;
        if (s == null) return true;
        if (len <= 0 || len > MAX_FRAME) return false;
        int frame = ++frameNo, count = (len + FRAG - 1) / FRAG;
        byte[] m = new byte[10 + FRAG];
        for (int i = 0; i < count; i++) {
            int n = Math.min(FRAG, len - i * FRAG);
            m[0] = 1;
            Wire.w32(m, 1, frame);
            Wire.w16(m, 5, i);
            Wire.w16(m, 7, count);
            m[9] = (byte) (key ? 1 : 0);
            System.arraycopy(au, i * FRAG, m, 10, n);
            byte[] sealed;
            try { sealed = s.tx.seal(m, 10 + n); } catch (Exception e) { return false; }
            synchronized (ring) {
                ring[ringPos] = sealed;
                ringFrame[ringPos] = frame;
                ringIdx[ringPos] = i;
                ringPos = ringPos + 1 & RING - 1;
            }
            raw(sealed, s.addr);
            // The Vita's Wi-Fi buffer is small: spread long bursts out.
            if (i % 12 == 11 && i < count - 1) LockSupport.parkNanos(900000);
        }
        return true;
    }

    public void audio(byte[] block) {
        Session s = live;
        if (s == null) return;
        byte[] m = new byte[5 + block.length];
        m[0] = 2;
        Wire.w32(m, 1, ++audioSeq);
        System.arraycopy(block, 0, m, 5, block.length);
        send(s, m, m.length);
    }
}
