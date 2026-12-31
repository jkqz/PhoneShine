package phoneshine.app;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class Net {
    /** Addresses a console could reach, the phone's own hotspot first. */
    static List<String> addresses() {
        List<String> own = new ArrayList<>(), wifi = new ArrayList<>();
        try {
            for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!n.isUp() || n.isLoopback() || n.getName().matches("(v4-)?(rmnet|ccmni|tun|ppp|pdp|dummy|wwan|clat|ipsec).*")) continue;
                for (InetAddress a : Collections.list(n.getInetAddresses()))
                    if (a instanceof Inet4Address && a.isSiteLocalAddress()) (n.getName().equals("wlan0") ? wifi : own).add(a.getHostAddress());
            }
        } catch (Exception ignored) { }
        own.addAll(wifi);
        return own;
    }

    /** Joined to a Wi-Fi network. The phone's own hotspot does not count, for Android's wireless debugging either. */
    static boolean onWifi(Context c) { return has(c, NetworkCapabilities.TRANSPORT_WIFI); }
    static boolean vpn(Context c) { return has(c, NetworkCapabilities.TRANSPORT_VPN); }

    private static boolean has(Context c, int transport) {
        ConnectivityManager m = c.getSystemService(ConnectivityManager.class);
        for (Network n : m.getAllNetworks()) {
            NetworkCapabilities k = m.getNetworkCapabilities(n);
            // A VPN also reports the network that it runs over.
            if (k != null && k.hasTransport(transport)
                    && (transport == NetworkCapabilities.TRANSPORT_VPN || !k.hasTransport(NetworkCapabilities.TRANSPORT_VPN))) return true;
        }
        return false;
    }
}
