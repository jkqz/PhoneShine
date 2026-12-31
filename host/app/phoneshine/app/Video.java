package phoneshine.app;

import android.hardware.display.VirtualDisplay;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.os.Bundle;
import android.util.Log;
import android.view.Surface;
import java.nio.ByteBuffer;
import phoneshine.core.HostServer;
import phoneshine.core.SpsPatcher;
import phoneshine.core.TouchMapper;

/** Screen to H.264, for one connection. */
final class Video {
    private final MediaCodec codec;
    private final Surface surface;
    private final VirtualDisplay display;
    private final HostServer server;
    private final Thread thread;
    private volatile boolean stop;
    private final Object lock = new Object();
    private boolean closed;
    private long lastNudge = System.nanoTime();
    private volatile long lastOut = System.nanoTime();

    Video(VirtualDisplay d, HostServer s, int fps, int kbps) throws Exception {
        display = d;
        server = s;
        MediaCodec c = null;
        Exception problem = null;
        // Not every phone accepts every option, so fall back to simpler settings.
        for (int attempt = 0; attempt < 3 && c == null; attempt++) {
            MediaCodec t = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
            try {
                t.configure(format(fps, kbps, attempt), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                c = t;
            } catch (Exception e) {
                Log.w("PhoneShine", "encoder settings " + attempt, e);
                problem = e;
                t.release();
            }
        }
        if (c == null) throw problem;
        codec = c;
        surface = codec.createInputSurface();
        codec.start();
        display.setSurface(surface);
        thread = new Thread(this::run, "phoneshine-video");
        thread.setPriority(Thread.MAX_PRIORITY);
        thread.start();
    }

    private static MediaFormat format(int fps, int kbps, int attempt) {
        MediaFormat f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, TouchMapper.VIDEO_W, TouchMapper.VIDEO_H);
        f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        f.setInteger(MediaFormat.KEY_BIT_RATE, kbps * 1000);
        f.setInteger(MediaFormat.KEY_FRAME_RATE, fps);
        f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 10);
        f.setFloat("max-fps-to-encoder", fps);
        f.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100000);
        f.setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0);
        if (attempt < 2) {
            f.setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR);
            f.setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT601_NTSC);
            f.setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED);
            f.setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO);
        }
        if (attempt < 1) {
            f.setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline);
            f.setInteger(MediaFormat.KEY_LEVEL, MediaCodecInfo.CodecProfileLevel.AVCLevel32);
            f.setInteger(MediaFormat.KEY_LATENCY, 1);
            f.setInteger(MediaFormat.KEY_PRIORITY, 0);
        }
        return f;
    }

    void keyFrame() {
        set(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
        synchronized (lock) {
            long now = System.nanoTime();
            if (closed || now - lastOut < 250000000L || now - lastNudge < 1000000000L) return;
            lastNudge = now; // still picture: make Android draw it once more
            display.setSurface(null);
            display.setSurface(surface);
        }
    }

    void bitrate(int kbps) { set(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, kbps * 1000); }

    private void set(String key, int v) {
        Bundle b = new Bundle();
        b.putInt(key, v);
        try { codec.setParameters(b); } catch (IllegalStateException ignored) { }
    }

    private void run() {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        byte[] config = new byte[0], buf = new byte[256 * 1024];
        try {
            while (!stop) {
                int i = codec.dequeueOutputBuffer(info, 20000);
                if (i < 0) continue;
                ByteBuffer o = codec.getOutputBuffer(i);
                if (o != null && info.size > 0) {
                    o.position(info.offset);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                        byte[] raw = new byte[info.size];
                        o.get(raw);
                        config = SpsPatcher.patch(raw);
                    } else {
                        boolean key = (info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0;
                        int head = key ? config.length : 0, n = head + info.size;
                        if (buf.length < n) buf = new byte[n * 2];
                        System.arraycopy(config, 0, buf, 0, head);
                        o.get(buf, head, info.size);
                        lastOut = System.nanoTime();
                        if (key && spsAt(buf, head)) { // this encoder already repeats its settings
                            byte[] p = SpsPatcher.patch(java.util.Arrays.copyOfRange(buf, head, n));
                            System.arraycopy(p, 0, buf = java.util.Arrays.copyOf(buf, Math.max(buf.length, p.length)), 0, n = p.length);
                        }
                        if (!server.video(buf, n, key)) keyFrame();
                    }
                }
                codec.releaseOutputBuffer(i, false);
            }
        } catch (IllegalStateException e) {
            if (!stop) Log.e("PhoneShine", "encoder stopped", e);
        }
    }

    private static boolean spsAt(byte[] b, int o) {
        int i = b[o + 2] == 1 ? o + 3 : o + 4;
        return (b[i] & 31) == 7;
    }

    void close() {
        stop = true;
        try { thread.join(500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        // Android 14 itself crashes, and restarts the phone's whole interface, if a display is ever given a released surface.
        synchronized (lock) {
            closed = true;
            display.setSurface(null);
        }
        try { codec.stop(); } catch (IllegalStateException ignored) { }
        codec.release();
        surface.release();
    }
}
