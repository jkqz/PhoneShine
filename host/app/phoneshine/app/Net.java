package phoneshine.app;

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
}
