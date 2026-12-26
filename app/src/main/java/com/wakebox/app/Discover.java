package com.wakebox.app;

import android.content.Context;

import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Everything about finding computers on the Wi-Fi the phone is connected to:
 * "am I on the same network as this PC?", "is it on right now?" and "which computers are here?".
 * Newer Android versions hide the ARP table, so the MAC address is read from the PC itself
 * (a NetBIOS name query, which Windows answers with its name and MAC address).
 */
public class Discover {

    public static class Found {
        public String ip = "";
        public String name = "";
        public String mac = "";
        public boolean pcLike;
    }

    /** The phone's own address on the Wi-Fi / Ethernet it is connected to: {ip, prefix length}, or null. */
    private static String[] own() {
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
                for (InterfaceAddress ia : ni.getInterfaceAddresses()) {
                    InetAddress a = ia.getAddress();
                    if (a instanceof Inet4Address && a.isSiteLocalAddress()) {
                        return new String[]{a.getHostAddress(), Integer.toString(ia.getNetworkPrefixLength())};
                    }
                }
            }
        } catch (Exception e) {
            // no network
        }
        return null;
    }

    public static boolean onLan() {
        return own() != null;
    }

    private static long toLong(String ip) {
        String[] p = ip.split("\\.");
        long v = 0;
        for (int i = 0; i < 4; i++) v = (v << 8) | (Integer.parseInt(p[i].trim()) & 255);
        return v;
    }

    private static String base(String ip) {
        return ip.substring(0, ip.lastIndexOf('.') + 1);
    }

    /** True when this phone is connected to the same local network as the given address. */
    public static boolean sameLan(String ip) {
        if (!NetTest.isIp(ip)) return false;
        String[] me = own();
        if (me == null) return false;
        try {
            int pre = Integer.parseInt(me[1]);
            if (pre < 8 || pre > 30) pre = 24;
            long mask = (0xFFFFFFFFL << (32 - pre)) & 0xFFFFFFFFL;
            return (toLong(ip) & mask) == (toLong(me[0]) & mask);
        } catch (Exception e) {
            return false;
        }
    }

    /** True when something answered: the connection opened, or the machine actively refused it. */
    private static boolean tcp(String ip, int port, int ms) {
        Socket s = new Socket();
        try {
            s.connect(new InetSocketAddress(ip, port), ms);
            return true;
        } catch (IOException e) {
            String m = String.valueOf(e.getMessage()).toLowerCase(Locale.US);
            return m.contains("refused");
        } finally {
            try { s.close(); } catch (Exception e2) { }
        }
    }

    /** Quick "is this PC on?": tries several ports at the same time, about a second at most. */
    public static boolean aliveFast(final String ip) {
        final int[] ports = new int[]{445, 135, 3389, 139, 5357, 80, 22, 7};
        final AtomicBoolean hit = new AtomicBoolean(false);
        final CountDownLatch done = new CountDownLatch(ports.length);
        for (int i = 0; i < ports.length; i++) {
            final int port = ports[i];
            new Thread(new Runnable() {
                public void run() {
                    try {
                        if (tcp(ip, port, 700)) hit.set(true);
                    } finally {
                        done.countDown();
                    }
                }
            }).start();
        }
        try {
            done.await(1300, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            // use what we have
        }
        return hit.get();
    }

    // ---------------- NetBIOS name query (gives the name and the MAC address) ----------------

    private static byte[] nbQuery() {
        byte[] q = new byte[50];
        q[0] = 0x13;
        q[1] = 0x37;
        q[5] = 1;            // one question
        q[12] = 0x20;        // name length
        q[13] = 'C';         // "*" encoded
        q[14] = 'K';
        for (int i = 15; i < 45; i++) q[i] = 'A';   // 15 zero bytes encoded
        q[45] = 0;
        q[47] = 0x21;        // NBSTAT
        q[49] = 1;           // class IN
        return q;
    }

    private static void parseNb(byte[] d, int len, Found f) {
        try {
            int p = 12;
            while (p < len && d[p] != 0) {
                if ((d[p] & 0xC0) == 0xC0) {
                    p += 1;
                    break;
                }
                p += (d[p] & 0xFF) + 1;
            }
            p += 1;
            p += 10;
            if (p >= len) return;
            int n = d[p++] & 0xFF;
            String name = "";
            boolean complete = true;
            for (int i = 0; i < n; i++) {
                if (p + 18 > len) {
                    complete = false;
                    break;
                }
                int suffix = d[p + 15] & 0xFF;
                int flags = ((d[p + 16] & 0xFF) << 8) | (d[p + 17] & 0xFF);
                if (name.length() == 0 && suffix == 0 && (flags & 0x8000) == 0) {
                    name = new String(d, p, 15, "US-ASCII").trim();
                }
                p += 18;
            }
            f.name = name;
            if (complete && p + 6 <= len) {
                StringBuilder m = new StringBuilder();
                boolean any = false;
                for (int i = 0; i < 6; i++) {
                    int b = d[p + i] & 0xFF;
                    if (b != 0) any = true;
                    if (i > 0) m.append(':');
                    m.append(String.format(Locale.US, "%02X", b));
                }
                if (any) f.mac = m.toString();
            }
        } catch (Exception e) {
            // not a name reply
        }
    }

    private static void nbSweep(String base, String self, HashMap<String, Found> out) {
        DatagramSocket s = null;
        try {
            s = new DatagramSocket();
            s.setSoTimeout(250);
            byte[] q = nbQuery();
            for (int i = 1; i < 255; i++) {
                String ip = base + i;
                if (ip.equals(self)) continue;
                try {
                    s.send(new DatagramPacket(q, q.length, InetAddress.getByName(ip), 137));
                } catch (Exception e) {
                    // next one
                }
            }
            long end = System.currentTimeMillis() + 2200;
            byte[] buf = new byte[1024];
            while (System.currentTimeMillis() < end) {
                DatagramPacket dp = new DatagramPacket(buf, buf.length);
                try {
                    s.receive(dp);
                } catch (SocketTimeoutException e) {
                    continue;
                }
                Found f = new Found();
                f.ip = dp.getAddress().getHostAddress();
                parseNb(buf, dp.getLength(), f);
                if (f.name.length() > 0 || f.mac.length() > 0) out.put(f.ip, f);
            }
        } catch (Exception e) {
            // no answers
        } finally {
            if (s != null) s.close();
        }
    }

    /** Replies are sometimes lost on Wi-Fi: ask a computer again if its MAC did not arrive. */
    private static void nbRetry(String ip, Found f) {
        DatagramSocket s = null;
        try {
            s = new DatagramSocket();
            s.setSoTimeout(500);
            byte[] q = nbQuery();
            byte[] buf = new byte[1024];
            for (int i = 0; i < 3 && f.mac.length() == 0; i++) {
                s.send(new DatagramPacket(q, q.length, InetAddress.getByName(ip), 137));
                DatagramPacket dp = new DatagramPacket(buf, buf.length);
                try {
                    s.receive(dp);
                } catch (SocketTimeoutException e) {
                    continue;
                }
                if (ip.equals(dp.getAddress().getHostAddress())) parseNb(buf, dp.getLength(), f);
            }
        } catch (Exception e) {
            // it does not answer name queries
        } finally {
            if (s != null) s.close();
        }
    }

    /** 2 when the machine has a typical computer service open (file sharing, remote desktop, SSH). */
    private static int probe(String ip) {
        int[] ports = new int[]{445, 3389, 135, 22};
        for (int i = 0; i < ports.length; i++) {
            Socket s = new Socket();
            try {
                s.connect(new InetSocketAddress(ip, ports[i]), 400);
                return 2;
            } catch (IOException e) {
                // closed or silent
            } finally {
                try { s.close(); } catch (Exception e2) { }
            }
        }
        return 0;
    }

    /** Works on older Android versions only; newer ones hide this table. */
    static String macFromArp(String ip) {
        BufferedReader r = null;
        try {
            r = new BufferedReader(new FileReader("/proc/net/arp"));
            r.readLine();
            String line;
            while ((line = r.readLine()) != null) {
                String[] p = line.trim().split("\\s+");
                if (p.length >= 4 && p[0].equals(ip)) {
                    String m = Wol.normalize(p[3]);
                    if (m != null && !"00:00:00:00:00:00".equals(m)) return m;
                }
            }
        } catch (Exception e) {
            // not readable
        } finally {
            try { if (r != null) r.close(); } catch (IOException e) { }
        }
        return null;
    }

    /** Looks for computers on the local network. Blocking (about 10 seconds): run it off the main thread. */
    public static List<Found> scan() {
        List<Found> out = new ArrayList<Found>();
        String[] me = own();
        if (me == null) return out;
        String base = base(me[0]);
        HashMap<String, Found> m = new HashMap<String, Found>();
        nbSweep(base, me[0], m);

        ExecutorService ex = Executors.newFixedThreadPool(64);
        ArrayList<String> ips = new ArrayList<String>();
        ArrayList<Future<Integer>> fs = new ArrayList<Future<Integer>>();
        for (int i = 1; i < 255; i++) {
            final String ip = base + i;
            if (ip.equals(me[0])) continue;
            ips.add(ip);
            fs.add(ex.submit(new Callable<Integer>() {
                public Integer call() {
                    return Integer.valueOf(probe(ip));
                }
            }));
        }
        for (int i = 0; i < fs.size(); i++) {
            try {
                if (fs.get(i).get(25, TimeUnit.SECONDS).intValue() == 2) {
                    String ip = ips.get(i);
                    Found f = m.get(ip);
                    if (f == null) {
                        f = new Found();
                        f.ip = ip;
                        m.put(ip, f);
                    }
                    f.pcLike = true;
                }
            } catch (Exception e) {
                // skip this address
            }
        }
        ex.shutdownNow();

        for (Found f : m.values()) {
            if (f.mac.length() == 0) nbRetry(f.ip, f);
            if (f.mac.length() == 0) {
                String a = macFromArp(f.ip);
                if (a != null) f.mac = a;
            }
            out.add(f);
        }
        Collections.sort(out, new Comparator<Found>() {
            public int compare(Found a, Found b) {
                int ma = a.mac.length() > 0 ? 0 : 1;
                int mb = b.mac.length() > 0 ? 0 : 1;
                if (ma != mb) return ma - mb;
                try {
                    return Long.valueOf(toLong(a.ip)).compareTo(Long.valueOf(toLong(b.ip)));
                } catch (Exception e) {
                    return 0;
                }
            }
        });
        return out;
    }

    /**
     * At home, fills in the IP address of saved computers that have none (found by their MAC address).
     * Returns true if something was saved. Blocking (about 3 seconds).
     */
    public static boolean learnIps(Context c, Prefs p) {
        String[] me = own();
        if (me == null) return false;
        List<Pc> list = p.pcs();
        boolean missing = false;
        for (int i = 0; i < list.size(); i++) {
            if (!NetTest.isIp(list.get(i).ip)) missing = true;
        }
        if (!missing) return false;
        HashMap<String, Found> m = new HashMap<String, Found>();
        nbSweep(base(me[0]), me[0], m);
        boolean changed = false;
        for (int i = 0; i < list.size(); i++) {
            Pc x = list.get(i);
            if (NetTest.isIp(x.ip)) continue;
            String ip = null;
            for (Found f : m.values()) {
                if (x.mac.equals(f.mac)) ip = f.ip;
            }
            if (ip == null) ip = NetTest.ipFromArp(x.mac);
            if (ip != null && NetTest.isIp(ip)) {
                x.ip = ip;
                changed = true;
                AppLog.add(c, "found the address of " + x.name + " on this network: " + ip);
            }
        }
        if (changed) p.savePcs(list);
        return changed;
    }
}
