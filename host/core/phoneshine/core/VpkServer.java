package phoneshine.core;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;

/** A tiny web server with one file on it. */
public final class VpkServer {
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
            for (String h; (h = r.readLine()) != null && !h.isEmpty();) { }
            String[] q = line.split(" ");
            boolean head = q[0].equals("HEAD"), found = q.length > 1 && q[1].equals("/PhoneShine.vpk") && (head || q[0].equals("GET"));
            OutputStream o = s.getOutputStream();
            o.write((found ? "HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\nContent-Disposition: attachment; filename=PhoneShine.vpk\r\nContent-Length: "
                    + file.length + "\r\nConnection: close\r\n\r\n" : "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").getBytes("US-ASCII"));
            if (found && !head) o.write(file);
            o.flush();
        } catch (java.io.IOException ignored) { }
    }
}
