package phoneshine.app;

import android.annotation.SuppressLint;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.projection.MediaProjection;
import android.util.Log;
import phoneshine.core.Adpcm;
import phoneshine.core.HostServer;

/** The phone's own game and media sound (never the microphone), for one connection. */
final class Audio {
    private final AudioRecord record;
    private final Thread thread;
    private volatile boolean stop;

    @SuppressLint("MissingPermission")
    Audio(MediaProjection p, HostServer server) {
        AudioPlaybackCaptureConfiguration c = new AudioPlaybackCaptureConfiguration.Builder(p)
                .addMatchingUsage(AudioAttributes.USAGE_GAME).addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN).build();
        AudioFormat f = new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(48000)
                .setChannelMask(AudioFormat.CHANNEL_IN_STEREO).build();
        record = new AudioRecord.Builder().setAudioFormat(f).setBufferSizeInBytes(480 * 4 * 8).setAudioPlaybackCaptureConfig(c).build();
        record.startRecording();
        thread = new Thread(() -> {
            short[] pcm = new short[HostServer.AUDIO_SAMPLES * 2];
            Adpcm enc = new Adpcm();
            int quiet = 0;
            while (!stop) {
                int n = 0;
                while (n < pcm.length && !stop) {
                    int r = record.read(pcm, n, pcm.length - n);
                    if (r <= 0) { if (!stop) Log.w("PhoneShine", "audio read " + r); return; }
                    n += r;
                }
                boolean silent = true;
                for (short s : pcm) if (s != 0) { silent = false; break; }
                quiet = silent ? quiet + 1 : 0;
                if (quiet < 20) server.audio(enc.encode(pcm, HostServer.AUDIO_SAMPLES));
            }
        }, "phoneshine-audio");
        thread.setPriority(Thread.MAX_PRIORITY);
        thread.start();
    }

    void close() {
        stop = true;
        try { record.stop(); } catch (IllegalStateException ignored) { }
        try { thread.join(500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        record.release();
    }
}
