package com.wakebox.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;

/** Asks the WakeBox program on a computer of this network to shut it down, and waits for its answer. */
class PowerOff {
    private static final int PORT = 47616;

    static void send(final Context c, final String ip, final String mac, final String key) {
        new Thread(new Runnable() {
            public void run() {
                boolean ok = false;
                DatagramSocket s = null;
                try {
                    s = new DatagramSocket();
                    byte[] msg = Auth.sign(key, "OFF|" + ip).getBytes("UTF-8");
                    DatagramPacket out = new DatagramPacket(msg, msg.length, InetAddress.getByName(ip), PORT);
                    s.connect(out.getSocketAddress());
                    s.setSoTimeout(1500);
                    for (int i = 0; i < 3 && !ok; i++) {
                        s.send(out);
                        try {
                            DatagramPacket in = new DatagramPacket(new byte[16], 16);
                            s.receive(in);
                            ok = "OK".equals(new String(in.getData(), 0, in.getLength(), "UTF-8"));
                        } catch (java.io.IOException retry) {
                            // no answer yet
                        }
                    }
                } catch (Exception e) {
                    ok = false;
                } finally {
                    if (s != null) s.close();
                }
                final int text = ok ? R.string.shutdown_ok : R.string.shutdown_fail;
                new Handler(Looper.getMainLooper()).post(new Runnable() {
                    public void run() {
                        if (text == R.string.shutdown_ok && MainBase.current != null) {
                            MainBase.current.pcUp.put(mac, Integer.valueOf(2));   // the button wakes again
                            MainBase.current.refreshHero();
                        }
                        // the reason for a failure is too long for a toast
                        if (text == R.string.shutdown_fail && MainBase.current != null && !MainBase.current.isFinishing()) {
                            new Dlg(MainBase.current).setMessage(c.getString(text))
                                    .setPositiveButton(c.getString(android.R.string.ok), null).show();
                        } else {
                            Toast.makeText(c, text, Toast.LENGTH_LONG).show();
                        }
                    }
                });
            }
        }).start();
    }
}
