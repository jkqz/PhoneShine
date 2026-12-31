package phoneshine.app;

import android.app.Activity;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.ServerSocket;
import java.util.List;
import phoneshine.core.VpkServer;

/** Hands PhoneShine.vpk to VitaShell over Wi-Fi: VitaShell scans the code and downloads from this phone. */
public final class InstallActivity extends Activity {
    private ImageView code;
    private TextView address;
    private int pick;
    private ServerSocket socket;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        int m = Ui.dp(this, 18);
        l.setPadding(m, m, m, m * 2);
        Ui.add(l, Ui.bold(Ui.text(this, "Install on Vita", 26, Ui.TEXT)), 6);
        code = new ImageView(this);
        code.setBackground(Ui.box(this, 0xFFFFFFFF, 14));
        int side = Ui.dp(this, 270);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(side, side);
        p.gravity = Gravity.CENTER_HORIZONTAL;
        p.topMargin = m;
        l.addView(code, p);
        Ui.add(l, address = Ui.text(this, "", 14, Ui.DIM), 10);
        address.setGravity(Gravity.CENTER);
        address.setOnClickListener(v -> { pick++; draw(); });
        Ui.add(l, Ui.text(this, "1. Connect the Vita to the same Wi-Fi as this phone, or to this phone's hotspot.\n"
                + "2. Open VitaShell on the Vita. In the list of drives (ux0: and so on), press \u25CB to open the code scanner. If \u25CB is your confirm button, try \u2715.\n"
                + "3. Point the Vita's back camera at the code (a phone's camera app will not work) and confirm the download, then the install.\n"
                + "4. Keep this screen open until VitaShell has finished.", 15, Ui.TEXT), 18);
        ScrollView s = new ScrollView(this);
        s.addView(l, new FrameLayout.LayoutParams(-1, -2));
        setContentView(s);
        try {
            byte[] vpk = read(getAssets().open("PhoneShine.vpk"));
            socket = VpkServer.start(8099, vpk);
        } catch (Exception e) {
            address.setText("Could not start: " + e.getMessage());
        }
    }

    @Override protected void onResume() { super.onResume(); draw(); }

    private void draw() {
        if (socket == null) return;
        List<String> a = Net.addresses();
        if (a.isEmpty()) { code.setImageDrawable(null); address.setText("Connect this phone to Wi-Fi or turn on its hotspot, then come back to this screen."); return; }
        String url = "http://" + a.get(pick % a.size()) + ":" + socket.getLocalPort() + "/PhoneShine.vpk";
        try {
            BitMatrix q = new QRCodeWriter().encode(url, BarcodeFormat.QR_CODE, 0, 0);
            int n = q.getWidth();
            Bitmap b = Bitmap.createBitmap(n * 16, n * 16, Bitmap.Config.RGB_565);
            for (int y = 0; y < n * 16; y++) for (int x = 0; x < n * 16; x++) b.setPixel(x, y, q.get(x / 16, y / 16) ? 0xFF000000 : 0xFFFFFFFF);
            code.setImageBitmap(b);
            address.setText(url + (a.size() > 1 ? "\nDoes not work? Tap here to try the phone's other address." : ""));
        } catch (Exception e) {
            address.setText(url);
        }
    }

    private static byte[] read(InputStream i) throws java.io.IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] b = new byte[65536];
        for (int n; (n = i.read(b)) > 0;) o.write(b, 0, n);
        i.close();
        return o.toByteArray();
    }

    @Override protected void onDestroy() {
        if (socket != null) try { socket.close(); } catch (java.io.IOException ignored) { }
        super.onDestroy();
    }
}
