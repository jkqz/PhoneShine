package phoneshine.core;

/** One finger on the phone screen, in 0..1 of the screen. */
public final class Pointer {
    public final int id;
    public final float x, y;
    public Pointer(int id, float x, float y) { this.id = id; this.x = x; this.y = y; }
}
