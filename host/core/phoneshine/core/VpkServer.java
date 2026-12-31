package phoneshine.core;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;

/**
 * A tiny web server with one file on it. VitaShell gets the file itself. A web browser gets a page first, because browsers
 * notice that a VPK is a ZIP inside and may save it as PhoneShine.zip, which VitaShell then does not offer to install.
 */
public final class VpkServer {
    private static final String PAGE = "<!DOCTYPE html><html lang=en><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'>"
            + "<title>PhoneShine</title><body style='font:18px/1.5 sans-serif;max-width:32em;margin:2em auto;padding:0 1em'>"
            + "<h1>Scan this code with VitaShell</h1><p>This code installs PhoneShine on a PS Vita. A phone camera or a web browser cannot do that."
            + "<p>On the Vita, open VitaShell. In the list of drives (ux0: and so on), press \u25CB, and point the back camera at the code."
            + "<p>Want to copy the file yourself? <a href='/PhoneShine.vpk?save'>Save PhoneShine.vpk</a>. If it is saved as .zip, rename it to PhoneShine.vpk. Do not unpack it.";

    public static ServerSocket start(int port, byte[] file) throws java.io.IOException {
        ServerSocket s;
        try { s = new ServerSocket(port); } catch (java.io.IOException e) { s = new ServerSocket(0); }
        final ServerSocket sock = s;
        Thread t = new Thread(() -> {
            while (!sock.isClosed()) {
                try {
                    Socket c = sock.accept();
                    Thread w = new Thread(() -> serve(c, file));
                    w.setDaemon(true);
                    w.start();
                } catch (java.io.IOException e) { /* closed, or a visitor gave up */ }
            }
        }, "phoneshine-vpk");
        t.setDaemon(true);
        t.start();
        return s;
    }

    private static void serve(Socket c, byte[] file) {
        try (Socket s = c) {
            s.setSoTimeout(10000);
            BufferedReader r = new BufferedReader(new InputStreamReader(s.getInputStream(), "US-ASCII"));
            String line = r.readLine();
            if (line == null) return;
            boolean browser = false;
            for (String h; (h = r.readLine()) != null && !h.isEmpty();)
                if (h.regionMatches(true, 0, "User-Agent:", 0, 11) && h.contains("Mozilla/")) browser = true;
            String[] q = line.split(" ");
            String path = q.length > 1 ? q[1] : "";
            boolean head = q[0].equals("HEAD"), save = path.equals("/PhoneShine.vpk?save");
            boolean found = (head || q[0].equals("GET")) && (save || path.equals("/PhoneShine.vpk"));
            boolean page = found && browser && !save;
            byte[] body = !found ? new byte[0] : page ? PAGE.getBytes("UTF-8") : file;
            // A type of its own, and nosniff, keep browsers from deciding that the file is a .zip.
            String about = page ? "Content-Type: text/html; charset=utf-8\r\n" : !found ? ""
                    : "Content-Type: " + (browser ? "application/x-vita-vpk\r\nX-Content-Type-Options: nosniff" : "application/octet-stream")
                    + "\r\nContent-Disposition: attachment; filename=PhoneShine.vpk\r\n";
            OutputStream o = s.getOutputStream();
            o.write(("HTTP/1.1 " + (found ? "200 OK" : "404 Not Found") + "\r\n" + about + "Cache-Control: no-store\r\nContent-Length: "
                    + body.length + "\r\nConnection: close\r\n\r\n").getBytes("US-ASCII"));
            if (!head) o.write(body);
            o.flush();
        } catch (java.io.IOException ignored) { }
    }
}
