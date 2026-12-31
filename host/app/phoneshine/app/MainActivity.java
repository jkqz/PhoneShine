package phoneshine.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.projection.MediaProjectionConfig;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import phoneshine.core.Crypto;

public final class MainActivity extends Activity {
    private TextView status, start, pairText, pairButton, controlText, touchButton, padButton, switchButton;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Controls.init(this);
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        int m = Ui.dp(this, 18);
        l.setPadding(m, m, m, m * 2);
        Ui.add(l, Ui.bold(Ui.text(this, "PhoneShine", 30, Ui.TEXT)), 6);
        Ui.add(l, Ui.text(this, "Play this phone's games on your PS Vita", 15, Ui.DIM), 2);

        LinearLayout c = Ui.card(this, "Sharing");
        Ui.add(c, status = Ui.text(this, "", 15, Ui.DIM), 6);
        Ui.add(c, start = Ui.button(this, "", true, this::toggle), 14);
        Ui.add(l, c, 18);

        c = Ui.card(this, "1. Get the Vita app");
        Ui.add(c, Ui.text(this, "Shows a code that VitaShell on your Vita can scan to install PhoneShine. No PC needed.", 15, Ui.DIM), 6);
        Ui.add(c, Ui.button(this, "Install on Vita", false, () -> startActivity(new Intent(this, InstallActivity.class))), 14);
        Ui.add(l, c, 14);

        c = Ui.card(this, "2. Pair");
        Ui.add(c, pairText = Ui.text(this, "", 15, Ui.DIM), 6);
        Ui.add(c, pairButton = Ui.button(this, "", false, this::pair), 14);
        Ui.add(l, c, 14);

        c = Ui.card(this, "3. Controls");
        Ui.add(c, controlText = Ui.text(this, "", 15, Ui.DIM), 6);
        Ui.add(c, touchButton = Ui.button(this, "Turn on touch controls", false, this::touch), 14);
        Ui.add(c, padButton = Ui.button(this, "", false, this::shizuku), 10);
        Ui.add(c, switchButton = Ui.button(this, "", false, () -> Controls.setGamepad(!Controls.wantsGamepad())), 10);
        Ui.add(c, Ui.button(this, "Edit button positions", false, () -> startActivity(new Intent(this, LayoutActivity.class))), 10);
        Ui.add(l, c, 14);

        ScrollView s = new ScrollView(this);
        s.addView(l, new FrameLayout.LayoutParams(-1, -2));
        setContentView(s);
    }

    @Override protected void onResume() { super.onResume(); Controls.watcher = this::show; show(); }
    @Override protected void onPause() { super.onPause(); Controls.watcher = null; }

    private void show() {
        boolean on = HostService.live != null;
        String s;
        if (on) {
            List<String> a = Net.addresses();
            s = HostService.status + (a.isEmpty() ? ".\nThis phone is not on Wi-Fi. Connect to Wi-Fi or turn on its hotspot."
                    : ".\nPhone address: " + String.join(" or ", a));
        } else s = "Off. Put the Vita on the same Wi-Fi as this phone, or on this phone's hotspot, then start.";
        if (Net.vpn(this)) s += "\n\nA VPN is on. If the Vita cannot find or reach this phone, turn the VPN off, or leave PhoneShine out of it in the VPN's settings.";
        if (HostService.problem != null) s = HostService.problem + "\n\n" + s;
        status.setText(s);
        start.setText(on ? "Stop" : "Start");
        String code = Prefs.code(this);
        pairText.setText(code == null ? "Type the code that the Vita app shows. You only do this once." : "Paired. If the Vita shows a new code, enter it here.");
        pairButton.setText(code == null ? "Enter code" : "Change code");

        boolean shell = Controls.shellReady(), touch = TouchService.live != null;
        int mode = Controls.mode();
        controlText.setText(mode == Controls.GAMEPAD ? "On: games see a real controller."
                : mode == Controls.TOUCH ? "On: the Vita's sticks and buttons press the phone's on-screen controls."
                : "Off. The picture will work, but the Vita cannot control the phone yet.\n\nTouch controls work on any phone, and with only a hotspot. "
                + "Controller mode feels better in games that support a gamepad, and needs the free Shizuku app, which has to be started on a Wi-Fi network once after each reboot.");
        touchButton.setVisibility(touch || shell ? View.GONE : View.VISIBLE);
        padButton.setVisibility(shell ? View.GONE : View.VISIBLE);
        padButton.setText(!Controls.shizukuInstalled() ? "Get Shizuku for controller mode"
                : Controls.shizukuRunning() ? "Allow controller mode" : "Start Shizuku for controller mode");
        switchButton.setVisibility(shell ? View.VISIBLE : View.GONE);
        switchButton.setText(Controls.wantsGamepad() ? "Switch to touch controls" : "Switch to controller");
    }

    private void toggle() {
        if (HostService.live != null) { startService(new Intent(this, HostService.class).setAction(HostService.STOP)); return; }
        if (Prefs.code(this) == null) { pair(); return; }
        List<String> want = new ArrayList<>();
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) want.add(Manifest.permission.RECORD_AUDIO);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            want.add(Manifest.permission.POST_NOTIFICATIONS);
        if (want.isEmpty()) capture();
        else if (want.contains(Manifest.permission.RECORD_AUDIO))
            new AlertDialog.Builder(this).setTitle("Game sound")
                    .setMessage("Android files \"record this phone's own sound\" under the microphone permission. PhoneShine only sends game and media sound to your Vita, never the microphone. You can say no and play without sound.")
                    .setPositiveButton("Continue", (d, w) -> requestPermissions(want.toArray(new String[0]), 1)).show();
        else requestPermissions(want.toArray(new String[0]), 1);
    }

    @Override public void onRequestPermissionsResult(int code, String[] p, int[] r) { if (code == 1) capture(); }

    private void capture() {
        MediaProjectionManager m = getSystemService(MediaProjectionManager.class);
        // Ask for the whole screen: positions would not match if only one app were shared.
        startActivityForResult(Build.VERSION.SDK_INT >= 34 ? m.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
                : m.createScreenCaptureIntent(), 2);
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        if (code != 2 || result != RESULT_OK || data == null) return;
        startForegroundService(new Intent(this, HostService.class).setAction(HostService.START)
                .putExtra(HostService.RESULT, result).putExtra(HostService.DATA, data));
    }

    private void pair() {
        EditText e = new EditText(this);
        e.setHint("XXXX-XXXX-XXXX");
        e.setSingleLine();
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        FrameLayout f = new FrameLayout(this);
        int m = Ui.dp(this, 22);
        f.setPadding(m, m / 3, m, 0);
        f.addView(e);
        AlertDialog d = new AlertDialog.Builder(this).setTitle("Pair with your Vita")
                .setMessage("Open PhoneShine on the Vita and type the 12 letters and numbers it shows. Dashes do not matter.")
                .setView(f).setPositiveButton("Pair", null).setNegativeButton("Cancel", null).show();
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String c = Crypto.cleanCode(e.getText().toString());
            if (c == null) { e.setError("That is not a full code. Check the Vita's screen."); return; }
            Prefs.code(this, c);
            HostService h = HostService.live;
            if (h != null) h.loadKey();
            d.dismiss();
            show();
        });
    }

    private void touch() {
        String help = "In the next screen, open \"PhoneShine controls\" and turn it on.";
        if (Build.VERSION.SDK_INT >= 33) help += "\n\nIf Android says the setting is restricted: open App info below, tap the three dots in the top corner, choose \"Allow restricted settings\", then come back here.";
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle("Touch controls").setMessage(help)
                .setPositiveButton("Open settings", (d, w) -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        if (Build.VERSION.SDK_INT >= 33) b.setNeutralButton("App info", (d, w) -> startActivity(
                new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))));
        b.show();
    }

    private void shizuku() {
        if (!Controls.shizukuInstalled()) {
            try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/"))); }
            catch (android.content.ActivityNotFoundException ignored) { }
        } else if (Controls.shizukuRunning()) Controls.askShizuku();
        else {
            boolean wifi = Net.onWifi(this);
            AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle(wifi ? "Start Shizuku" : "Shizuku needs Wi-Fi to start")
                    .setMessage((wifi ? "" : "This phone is not joined to a Wi-Fi network. Its own hotspot does not count: Android refuses wireless debugging without one.\n\n")
                            + "1. " + (wifi ? "" : "Join any Wi-Fi you trust, such as a friend's or another phone's hotspot. The Vita does not need to be on it.\n2. ")
                            + "In Developer options, turn on USB debugging and Wireless debugging. Then start Shizuku.\n" + (wifi ? "2. " : "3. ")
                            + "Come back here and tap \"Allow controller mode\".\n" + (wifi ? "3. " : "4. ")
                            + "Now you can leave the Wi-Fi and turn on the hotspot for the Vita. Shizuku should keep running until the phone restarts, if USB debugging stays on.")
                    .setPositiveButton("Open Shizuku", (d, w) -> openShizuku());
            if (!wifi && TouchService.live == null) b.setNeutralButton("Use touch controls", (d, w) -> touch());
            b.setNegativeButton("Cancel", null).show();
        }
    }

    private void openShizuku() {
        Intent i = getPackageManager().getLaunchIntentForPackage("moe.shizuku.privileged.api");
        if (i != null) startActivity(i);
    }
}
