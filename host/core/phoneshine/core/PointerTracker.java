package phoneshine.core;

import java.util.ArrayList;
import java.util.List;

/** Compares each set of fingers with the one before and emits the matching Android touch actions. */
public final class PointerTracker {
    public interface Sink {
        /** action: 0 down, 1 up, 2 move, 5 pointer down, 6 pointer up. index: which pointer went down or up. */
        void event(int action, int index, int[] ids, float[] x, float[] y, int n);
    }

    private final int[] slotOf = new int[16]; // Android pointer id to our id, -1 when free
    private final List<int[]> down = new ArrayList<>(); // {android id, our id}
    private final float[] px = new float[16], py = new float[16];
    private final Sink sink;

    public PointerTracker(Sink s) { sink = s; java.util.Arrays.fill(slotOf, -1); }

    public void update(int[] ids, float[] x, float[] y, int n) {
        for (int i = down.size() - 1; i >= 0; i--) {
            int[] d = down.get(i);
            if (find(ids, n, d[1]) >= 0) continue;
            emit(down.size() == 1 ? 1 : 6, i);
            down.remove(i);
            slotOf[d[0]] = -1;
        }
        boolean moved = false;
        for (int[] d : down) {
            int k = find(ids, n, d[1]);
            moved |= px[d[0]] != x[k] || py[d[0]] != y[k];
            px[d[0]] = x[k];
            py[d[0]] = y[k];
        }
        if (moved) emit(2, 0);
        for (int k = 0; k < n; k++) {
            boolean known = false;
            for (int[] d : down) known |= d[1] == ids[k];
            int s = 0;
            while (s < 16 && slotOf[s] >= 0) s++;
            if (known || s == 16) continue;
            slotOf[s] = ids[k];
            px[s] = x[k];
            py[s] = y[k];
            down.add(new int[] { s, ids[k] });
            emit(down.size() == 1 ? 0 : 5, down.size() - 1);
        }
    }

    private static int find(int[] ids, int n, int id) {
        for (int i = 0; i < n; i++) if (ids[i] == id) return i;
        return -1;
    }

    private void emit(int action, int index) {
        int n = down.size();
        int[] ids = new int[n];
        float[] x = new float[n], y = new float[n];
        for (int i = 0; i < n; i++) { ids[i] = down.get(i)[0]; x[i] = px[ids[i]]; y[i] = py[ids[i]]; }
        sink.event(action, index, ids, x, y, n);
    }
}
