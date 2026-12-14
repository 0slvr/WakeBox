package com.wakebox.app;

import android.content.Context;

import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.util.Enumeration;
import java.util.Locale;

/** Local test: sends the wake packet straight from the phone (no internet, no home box) to find out if the PC itself is set up right. */
public class NetTest {

    public interface Out {
        void line(String s);
        void ask();
    }

    public static void run(Context c, Prefs p, String ipInput, Out out) {
        String mac = p.mac();
        if (mac.length() == 0) {
            out.line("✗ " + Lang.str(c, R.string.t_no_mac));
            return;
        }
        String myIp = localIp();
        if (myIp == null) {
            out.line("✗ " + Lang.str(c, R.string.t_no_lan));
            return;
        }
        out.line("✓ " + Lang.str(c, R.string.t_on_lan, myIp));

        String ip = ipInput == null ? "" : ipInput.trim();
        if (ip.length() == 0) ip = p.pcIp();
        if (ip.length() == 0) {
            String fromArp = ipFromArp(mac);
            if (fromArp != null) {
                ip = fromArp;
                out.line(Lang.str(c, R.string.t_arp_ip, ip));
            }
        }
        if (!isIp(ip)) ip = "";

        if (ip.length() > 0) {
            p.setPcIp(ip);
            out.line(Lang.str(c, R.string.t_using_ip, ip));
            if (alive(ip)) {
                out.line("⚠ " + Lang.str(c, R.string.t_pc_on));
                return;
            }
        } else {
            out.line("ℹ " + Lang.str(c, R.string.t_no_ip));
        }

        out.line(Lang.str(c, R.string.t_sending));
        Wol.Result r = Wol.send(mac);
        out.line(Lang.str(c, R.string.t_sent, r.sent, r.targets, r.list));
        if (r.sent == 0) {
            out.line("✗ " + Lang.str(c, R.string.t_send_fail));
            return;
        }

        if (ip.length() > 0) {
            out.line(Lang.str(c, R.string.t_waiting));
            long t0 = System.currentTimeMillis();
            while (System.currentTimeMillis() - t0 < 90000) {
                try {
                    Thread.sleep(3000);
                } catch (InterruptedException e) {
                    return;
                }
                if (alive(ip)) {
                    int s = (int) ((System.currentTimeMillis() - t0) / 1000);
                    out.line("✓ " + Lang.str(c, R.string.t_success, s));
                    return;
                }
            }
            out.line(Lang.str(c, R.string.t_not_detected));
        } else {
            out.line(Lang.str(c, R.string.t_wait_minute));
        }
        out.ask();
    }

    private static boolean isIp(String s) {
        return s != null && s.matches("^\\d{1,3}(\\.\\d{1,3}){3}$");
    }

    private static String localIp() {
        try {
            Enumeration<NetworkInterface> en = NetworkInterface.getNetworkInterfaces();
            while (en != null && en.hasMoreElements()) {
                NetworkInterface ni = en.nextElement();
                String name = ni.getName() == null ? "" : ni.getName();
                if (!(name.startsWith("wlan") || name.startsWith("eth"))) continue;
                try {
                    if (!ni.isUp() || ni.isLoopback()) continue;
                } catch (Exception e) {
                    continue;
                }
                Enumeration<InetAddress> ad = ni.getInetAddresses();
                while (ad.hasMoreElements()) {
                    InetAddress a = ad.nextElement();
                    if (a instanceof Inet4Address && a.isSiteLocalAddress()) return a.getHostAddress();
                }
            }
        } catch (Exception e) {
            // fall through
        }
        return null;
    }

    /** Works on older Android versions only; newer ones hide this table. */
    private static String ipFromArp(String mac) {
        BufferedReader r = null;
        try {
            r = new BufferedReader(new FileReader("/proc/net/arp"));
            r.readLine();
            String line;
            while ((line = r.readLine()) != null) {
                String[] p = line.trim().split("\\s+");
                if (p.length >= 4 && p[3].toUpperCase(Locale.US).equals(mac)) return p[0];
            }
        } catch (Exception e) {
            // not readable
        } finally {
            try { if (r != null) r.close(); } catch (IOException e) { }
        }
        return null;
    }

    /** Best effort: a connection that succeeds or is actively refused means a machine answered. */
    private static boolean alive(String ip) {
        int[] ports = new int[]{445, 135, 3389, 139, 5357, 80, 22};
        for (int i = 0; i < ports.length; i++) {
            Socket s = new Socket();
            try {
                s.connect(new InetSocketAddress(ip, ports[i]), 600);
                return true;
            } catch (IOException e) {
                String m = String.valueOf(e.getMessage()).toLowerCase(Locale.US);
                if (m.contains("refused")) return true;
            } finally {
                try { s.close(); } catch (Exception e2) { }
            }
        }
        try {
            return InetAddress.getByName(ip).isReachable(1000);
        } catch (Exception e) {
            return false;
        }
    }
}
