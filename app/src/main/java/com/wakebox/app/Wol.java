package com.wakebox.app;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.Set;

public class Wol {

    /** Returns MAC as AA:BB:CC:DD:EE:FF, or null if invalid. */
    public static String normalize(String s) {
        if (s == null) return null;
        StringBuilder h = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch < 128 && Character.digit(ch, 16) >= 0) {
                h.append(Character.toUpperCase(ch));
            } else if (ch == ':' || ch == '-' || ch == '.' || ch == ' ') {
                continue;
            } else {
                return null;
            }
        }
        if (h.length() != 12) return null;
        StringBuilder o = new StringBuilder();
        for (int i = 0; i < 12; i += 2) {
            if (i > 0) o.append(':');
            o.append(h.substring(i, i + 2));
        }
        return o.toString();
    }

    /** Sends the magic packet on every network this device is connected to. Must run off the main thread. */
    public static int send(String mac) {
        byte[] m = new byte[6];
        String[] parts = mac.split(":");
        for (int i = 0; i < 6; i++) m[i] = (byte) Integer.parseInt(parts[i], 16);

        byte[] pkt = new byte[102];
        for (int i = 0; i < 6; i++) pkt[i] = (byte) 0xFF;
        for (int i = 6; i < 102; i += 6) System.arraycopy(m, 0, pkt, i, 6);

        Set<String> targets = new LinkedHashSet<String>();
        targets.add("255.255.255.255");
        try {
            Enumeration<NetworkInterface> en = NetworkInterface.getNetworkInterfaces();
            while (en != null && en.hasMoreElements()) {
                NetworkInterface ni = en.nextElement();
                try {
                    if (!ni.isUp() || ni.isLoopback()) continue;
                } catch (Exception e) {
                    continue;
                }
                for (InterfaceAddress ia : ni.getInterfaceAddresses()) {
                    InetAddress b = ia.getBroadcast();
                    if (b != null) targets.add(b.getHostAddress());
                }
            }
        } catch (Exception e) {
            // ignore, we still try 255.255.255.255
        }

        int sent = 0;
        int[] ports = new int[]{9, 7};
        for (int rep = 0; rep < 3; rep++) {
            for (String t : targets) {
                for (int port : ports) {
                    DatagramSocket s = null;
                    try {
                        s = new DatagramSocket();
                        s.setBroadcast(true);
                        s.send(new DatagramPacket(pkt, pkt.length, InetAddress.getByName(t), port));
                        sent++;
                    } catch (Exception e) {
                        // try the next one
                    } finally {
                        if (s != null) s.close();
                    }
                }
            }
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                break;
            }
        }
        return sent;
    }
}
