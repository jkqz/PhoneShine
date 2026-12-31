package phoneshine.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Bundle;
import android.view.MotionEvent;
import android.view.View;
import java.io.InputStream;
import phoneshine.core.Layout;

/** Drag the Vita's controls to where the game has its on-screen buttons. */
public final class LayoutActivity extends Activity {
    private Editor editor;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Controls.init(this); // Android may bring back this screen alone, after it closed the app in the background
        editor = new Editor(this);
        setContentView(editor);
    }

    @Override public void onWindowFocusChanged(boolean f) {
        super.onWindowFocusChanged(f);
        if (f) editor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
    }

    private void save() { Prefs.layout(this, editor.l); Controls.reloadLayout(); }
    @Override protected void onPause() { super.onPause(); save(); }

    void menu() {
        String[] items = { "Use a screenshot of the game as background", "Look speed: slower", "Look speed: faster", "Reset to Roblox layout", "Done" };
        new AlertDialog.Builder(this).setTitle("Look speed " + Math.round(editor.l.look * 100) + "%").setItems(items, (d, i) -> {
            if (i == 0) startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE), 1);
            if (i == 1) editor.l.look = Math.max(0.1f, editor.l.look / 1.25f);
            if (i == 2) editor.l.look = Math.min(2, editor.l.look * 1.25f);
            if (i == 3) editor.l = Layout.roblox();
            if (i == 4) finish();
            editor.invalidate();
        }).show();
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        try (InputStream i = getContentResolver().openInputStream(data.getData())) {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = 2;
            editor.back = BitmapFactory.decodeStream(i, null, o);
        } catch (Exception ignored) { }
        editor.invalidate();
    }

    private static final class Editor extends View {
        Layout l;
        Bitmap back;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int drag = -1;
        private float dx, dy, moved;
        private final float r;

        Editor(Context c) {
            super(c);
            l = Prefs.layout(c);
            r = Ui.dp(c, 23);
            setBackgroundColor(Ui.BG);
        }

        // Controls that are not in use wait in a row along the top.
        private float trayX(int i) {
            int k = 0;
            for (int j = 0; j < i; j++) if (!l.on[j]) k++;
            return r * 1.6f + k * r * 2.2f;
        }
        private float cx(int i) { return l.on[i] ? l.x[i] * getWidth() : trayX(i); }
        private float cy(int i) { return l.on[i] ? l.y[i] * getHeight() : r * 1.3f; }

        @Override protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            if (back != null) c.drawBitmap(back, null, new RectF(0, 0, w, h), null);
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xB0000000);
            c.drawRect(0, 0, w, r * 2.6f, p);
            p.setTextAlign(Paint.Align.CENTER);
            p.setTextSize(r * 0.6f);
            p.setColor(Ui.TEXT);
            c.drawText("Drag a control onto the game's button. Drag it back to the top to stop using it. Tap here for the menu.", w / 2f, h - r * 0.5f, p);
            for (int i = 0; i < Layout.COUNT; i++) {
                float x = cx(i), y = cy(i);
                if (i == drag) { x = dx; y = dy; }
                boolean stick = i < Layout.FIRST_BUTTON;
                float big = i == Layout.LSTICK && l.on[i] ? l.reach * h : stick && l.on[i] ? r * 1.8f : r;
                p.setStyle(Paint.Style.FILL);
                p.setColor(l.on[i] ? 0x705CC8FF : 0x60FFFFFF);
                c.drawCircle(x, y, big, p);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(r * 0.1f);
                p.setColor(l.on[i] ? Ui.GOLD : Ui.DIM);
                c.drawCircle(x, y, big, p);
                p.setStyle(Paint.Style.FILL);
                p.setColor(0xFFFFFFFF);
                p.setTextSize(r * (Layout.NAMES[i].length() > 2 ? 0.6f : 0.85f));
                c.drawText(Layout.NAMES[i], x, y + p.getTextSize() * 0.36f, p);
            }
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            float x = e.getX(), y = e.getY();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    drag = -1;
                    moved = 0;
                    float best = r * 1.5f;
                    for (int i = 0; i < Layout.COUNT; i++) {
                        float d = (float) Math.hypot(x - cx(i), y - cy(i));
                        if (d < best) { best = d; drag = i; }
                    }
                    break;
                case MotionEvent.ACTION_UP:
                    if (drag >= 0 && moved > 0) {
                        if (y < r * 2.6f) l.on[drag] = false;
                        else l.set(drag, x / getWidth(), y / getHeight());
                    } else if (drag < 0 && y > getHeight() - r * 1.6f) ((LayoutActivity) getContext()).menu();
                    drag = -1;
                    break;
                case MotionEvent.ACTION_CANCEL: drag = -1; break;
                default: moved = 1;
            }
            dx = x;
            dy = y;
            invalidate();
            return true;
        }
    }
}
