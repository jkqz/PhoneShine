package phoneshine.core;

/** IMA ADPCM stereo encoder: 4 bits a sample, every block can be decoded alone. */
public final class Adpcm {
    static final int[] STEP = {
        7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31, 34, 37, 41, 45, 50, 55, 60, 66, 73, 80, 88, 97, 107, 118,
        130, 143, 157, 173, 190, 209, 230, 253, 279, 307, 337, 371, 408, 449, 494, 544, 598, 658, 724, 796, 876, 963, 1060,
        1166, 1282, 1411, 1552, 1707, 1878, 2066, 2272, 2499, 2749, 3024, 3327, 3660, 4026, 4428, 4871, 5358, 5894, 6484,
        7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899, 15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767 };
    static final int[] INDEX = { -1, -1, -1, -1, 2, 4, 6, 8 };
    private final int[] pred = new int[2], idx = new int[2];

    public byte[] encode(short[] pcm, int samples) {
        byte[] out = new byte[8 + samples];
        for (int ch = 0; ch < 2; ch++) {
            out[4 * ch] = (byte) pred[ch];
            out[4 * ch + 1] = (byte) (pred[ch] >> 8);
            out[4 * ch + 2] = (byte) idx[ch];
        }
        for (int i = 0; i < samples; i++)
            out[8 + i] = (byte) (nibble(0, pcm[2 * i]) | nibble(1, pcm[2 * i + 1]) << 4);
        return out;
    }

    private int nibble(int ch, int s) {
        int step = STEP[idx[ch]], diff = s - pred[ch], n = 0;
        if (diff < 0) { n = 8; diff = -diff; }
        int d = step >> 3;
        if (diff >= step) { n |= 4; diff -= step; d += step; }
        if (diff >= step >> 1) { n |= 2; diff -= step >> 1; d += step >> 1; }
        if (diff >= step >> 2) { n |= 1; d += step >> 2; }
        pred[ch] = Math.max(-32768, Math.min(32767, pred[ch] + ((n & 8) != 0 ? -d : d)));
        idx[ch] = Math.max(0, Math.min(88, idx[ch] + INDEX[n & 7]));
        return n;
    }
}
