package phoneshine.core;

/** Little-endian helpers. */
final class Wire {
    static void w16(byte[] b, int o, int v) { b[o] = (byte) v; b[o + 1] = (byte) (v >> 8); }
    static void w32(byte[] b, int o, int v) { w16(b, o, v); w16(b, o + 2, v >> 16); }
    static void w64(byte[] b, int o, long v) { w32(b, o, (int) v); w32(b, o + 4, (int) (v >> 32)); }
    static int r8(byte[] b, int o) { return b[o] & 255; }
    static int r16(byte[] b, int o) { return r8(b, o) | r8(b, o + 1) << 8; }
    static int r32(byte[] b, int o) { return r16(b, o) | r16(b, o + 2) << 16; }
    static long r64(byte[] b, int o) { return r32(b, o) & 0xffffffffL | (long) r32(b, o + 4) << 32; }
}
