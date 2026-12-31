package phoneshine.core;

import java.io.ByteArrayOutputStream;

/**
 * Tells the decoder, inside the H.264 SPS, that frames never need reordering.
 * Without this the Vita's decoder may hold several frames back before showing them.
 */
public final class SpsPatcher {
    private final byte[] in;
    private int pos;
    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private int acc, bits;

    private SpsPatcher(byte[] rbsp) { in = rbsp; }

    /** Patches every SPS in an Annex B buffer. Returns the input if there is something it does not understand. */
    public static byte[] patch(byte[] annexB) {
        try {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            int i = next(annexB, 0);
            if (i < 0) return annexB;
            while (i < annexB.length) {
                int e = next(annexB, i), end = e < 0 ? annexB.length : e - 3;
                while (end > i && annexB[end - 1] == 0) end--; // zero before a 4 byte start code
                byte[] nal = java.util.Arrays.copyOfRange(annexB, i, end);
                if ((nal[0] & 31) == 7) nal = sps(nal);
                o.write(new byte[] { 0, 0, 0, 1 });
                o.write(nal);
                if (e < 0) break;
                i = e;
            }
            return o.toByteArray();
        } catch (Exception e) {
            return annexB;
        }
    }

    /** Index just after the next 00 00 01. */
    private static int next(byte[] b, int from) {
        for (int i = from; i + 3 <= b.length; i++) if (b[i] == 0 && b[i + 1] == 0 && b[i + 2] == 1) return i + 3;
        return -1;
    }

    private static byte[] sps(byte[] nal) {
        ByteArrayOutputStream r = new ByteArrayOutputStream();
        for (int i = 1, z = 0; i < nal.length; i++) {
            if (z >= 2 && nal[i] == 3) { z = 0; continue; }
            z = nal[i] == 0 ? z + 1 : 0;
            r.write(nal[i]);
        }
        SpsPatcher p = new SpsPatcher(r.toByteArray());
        p.rewrite();
        byte[] b = p.out.toByteArray();
        ByteArrayOutputStream e = new ByteArrayOutputStream();
        e.write(nal[0]);
        int z = 0;
        for (byte v : b) {
            if (z >= 2 && (v & 255) <= 3) { e.write(3); z = 0; }
            z = v == 0 ? z + 1 : 0;
            e.write(v);
        }
        return e.toByteArray();
    }

    private int bit() {
        int v = in[pos >> 3] >> 7 - (pos & 7) & 1; // runs off the end on bad input, which patch() catches
        pos++;
        return v;
    }
    private void put(int b) {
        acc = acc << 1 | b;
        if (++bits == 8) { out.write(acc); acc = bits = 0; }
    }
    private int copy(int n) {
        int v = 0;
        while (n-- > 0) { int b = bit(); put(b); v = v << 1 | b; }
        return v;
    }
    private int readUe() {
        int z = 0;
        while (bit() == 0) if (++z > 31) throw new IllegalStateException();
        int v = 1;
        while (z-- > 0) v = v << 1 | bit();
        return v - 1;
    }
    private void putUe(int v) {
        int n = 32 - Integer.numberOfLeadingZeros(++v);
        for (int i = 1; i < n; i++) put(0);
        for (int i = n - 1; i >= 0; i--) put(v >> i & 1);
    }
    private int ue() { int v = readUe(); putUe(v); return v; }

    private void rewrite() {
        int profile = copy(8);
        copy(16);
        ue();
        if (profile == 100 || profile == 110 || profile == 122 || profile == 244 || profile == 44) {
            int chroma = ue();
            if (chroma == 3) copy(1);
            ue(); ue();
            copy(1);
            if (copy(1) == 1) throw new IllegalStateException("scaling matrix");
        }
        ue();
        int poc = ue();
        if (poc == 0) ue();
        else if (poc == 1) { copy(1); ue(); ue(); for (int n = ue(); n > 0; n--) ue(); }
        int refs = ue();
        copy(1);
        ue(); ue();
        if (copy(1) == 0) copy(1);
        copy(1);
        if (copy(1) == 1) { ue(); ue(); ue(); ue(); }
        int vui = bit();
        put(1);
        if (vui == 1) vui();
        else for (int i = 0; i < 8; i++) put(0);
        put(1);
        put(1);           // motion_vectors_over_pic_boundaries_flag
        putUe(2); putUe(1);
        putUe(16); putUe(16);
        putUe(0);         // max_num_reorder_frames
        putUe(refs);      // max_dec_frame_buffering
        put(1);
        while (bits != 0) put(0);
    }

    /** Copies the VUI up to, and without, bitstream_restriction_flag. */
    private void vui() {
        if (copy(1) == 1 && copy(8) == 255) copy(32);
        if (copy(1) == 1) copy(1);
        if (copy(1) == 1) { copy(4); if (copy(1) == 1) copy(24); }
        if (copy(1) == 1) { ue(); ue(); }
        if (copy(1) == 1) copy(65);
        boolean nal = copy(1) == 1;
        if (nal) hrd();
        boolean vcl = copy(1) == 1;
        if (vcl) hrd();
        if (nal || vcl) copy(1);
        copy(1);
    }

    private void hrd() {
        int n = ue();
        copy(8);
        for (int i = 0; i <= n; i++) { ue(); ue(); copy(1); }
        copy(20);
    }
}
