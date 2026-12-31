package phoneshine.app;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

final class Ui {
    static final int BG = 0xFF0E1424, CARD = 0xFF19223A, TEXT = 0xFFEAF0FF, DIM = 0xFF9FB0D0, BLUE = 0xFF5CC8FF, GOLD = 0xFFFFD166, GREEN = 0xFF7BE0A3;

    static int dp(Context c, float v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }

    static GradientDrawable box(Context c, int color, float radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(c, radius));
        return d;
    }

    static TextView text(Context c, String s, float sp, int color) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setLineSpacing(0, 1.15f);
        return t;
    }

    static TextView bold(TextView t) { t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL)); return t; }

    static TextView button(Context c, String s, boolean primary, Runnable r) {
        TextView t = bold(text(c, s, 16, primary ? BG : BLUE));
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(c, 48));
        t.setPadding(dp(c, 18), dp(c, 8), dp(c, 18), dp(c, 8));
        t.setBackground(new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), box(c, primary ? BLUE : 0xFF24304F, 12), null));
        t.setOnClickListener(v -> r.run());
        return t;
    }

    static LinearLayout card(Context c, String title) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(dp(c, 18), dp(c, 16), dp(c, 18), dp(c, 18));
        l.setBackground(box(c, CARD, 18));
        l.addView(bold(text(c, title, 18, TEXT)));
        return l;
    }

    static void add(LinearLayout to, View v, float top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(to.getContext(), top);
        to.addView(v, p);
    }
}
