package phoneshine.app;

import android.content.Context;
import android.content.SharedPreferences;
import phoneshine.core.Layout;

final class Prefs {
    private static SharedPreferences p(Context c) { return c.getSharedPreferences("phoneshine", Context.MODE_PRIVATE); }
    static String code(Context c) { return p(c).getString("code", null); }
    static void code(Context c, String v) { p(c).edit().putString("code", v).apply(); }
    static boolean gamepad(Context c) { return p(c).getBoolean("gamepad", true); }
    static void gamepad(Context c, boolean v) { p(c).edit().putBoolean("gamepad", v).apply(); }
    static Layout layout(Context c) { return Layout.load(p(c).getString("layout", "")); }
    static void layout(Context c, Layout l) { p(c).edit().putString("layout", l.save()).apply(); }
}
