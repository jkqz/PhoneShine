import phoneshine.core.*;
import java.util.*;

public class UnitTest {
    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); System.out.println("ok " + what); }
    public static void main(String[] a) throws Exception {
        // letterbox: 2400x1080 phone in 960x544 video is 960x432, so bars of 56 px
        TouchMapper m = new TouchMapper(); Layout l = Layout.roblox(); Pad p = new Pad();
        p.touches = 1; p.id[0] = 5; p.x[0] = 0.5f; p.y[0] = 56f / 544;
        List<Pointer> r = m.step(p, l, true, 2400, 1080, .01f);
        check(r.size() == 1 && Math.abs(r.get(0).x - .5) < 1e-3 && r.get(0).y < 1e-3, "touch maps to top edge");
        p.y[0] = 0; check(m.step(p, l, true, 2400, 1080, .01f).get(0).y == 0, "drag may leave the picture");
        p.touches = 0; m.step(p, l, true, 2400, 1080, .01f); p.touches = 1;
        check(m.step(p, l, true, 2400, 1080, .01f).isEmpty(), "touch starting in the bar is ignored");
        p = new Pad(); p.lx = 255; p.buttons = Pad.CROSS;
        r = m.step(p, l, true, 2400, 1080, .01f); check(r.size() == 2 && r.get(0).x == l.x[0], "stick lands in the middle, with jump held");
        r = m.step(p, l, true, 2400, 1080, .01f); check(r.get(0).x > l.x[0] + .05, "then pushes right");
        check(m.step(p, l, false, 2400, 1080, .01f).isEmpty(), "gamepad mode sends no fake touches");
        p = new Pad(); p.rx = 255; int lifts = 0; float last = 0;
        for (int i = 0; i < 300; i++) { r = m.step(p, l, true, 2400, 1080, .01f); if (r.isEmpty()) lifts++; else check2(r.get(0).x < .99); }
        check(lifts >= 3 && lifts < 20, "camera drag re-centres: " + lifts);
        Layout q = Layout.load(l.save()); check(q.save().equals(l.save()), "layout round trip");
        check(Layout.load("junk").save().equals(Layout.roblox().save()), "bad layout falls back");
        // every event stream must be legal: down first, up last, no duplicate ids
        Random rnd = new Random(1); Set<Integer> down = new HashSet<>(); int[] ev = new int[1];
        PointerTracker t = new PointerTracker((act, idx, ids, x, y, n) -> {
            ev[0]++; Set<Integer> s = new HashSet<>(); for (int i = 0; i < n; i++) s.add(ids[i]);
            if (s.size() != n) throw new AssertionError("dup");
            if (act == 0 || act == 5) { if (down.contains(ids[idx]) || (act == 0) != down.isEmpty()) throw new AssertionError("down"); down.add(ids[idx]); }
            if (!s.equals(down)) throw new AssertionError("set");
            if (act == 1 || act == 6) { if ((act == 1) != (down.size() == 1)) throw new AssertionError("up"); down.remove(ids[idx]); }
        });
        for (int k = 0; k < 20000; k++) { int n = 0; int[] ids = new int[10]; float[] x = new float[10];
            for (int i = 0; i < 40 && n < 10; i++) if (rnd.nextInt(8) == 0) { ids[n] = i; x[n++] = rnd.nextInt(3); }
            t.update(ids, x, x, n); if (down.size() != n) throw new AssertionError("count"); }
        check(ev[0] > 20000, "20000 random finger changes gave a legal event stream");
        byte[] rep = HidPad.report(Pad.CROSS | Pad.UP | Pad.RIGHT | Pad.R2, 255, 0, 128, 128);
        check((rep[0] & 255) == 255 && rep[2] == 0 && rep[12] == 1 && rep[14] == 2 && rep[11] == 127, "pad report");
        check((rep[4] & 255 | (rep[5] & 255) << 8) == 32768, "stick centre");
        check(Crypto.cleanCode("abcd-efgh 2345") != null && Crypto.cleanCode("ABCD-EFGH-1345") == null, "pairing code check");
    }
    static void check2(boolean b) { if (!b) throw new AssertionError("range"); }
}
