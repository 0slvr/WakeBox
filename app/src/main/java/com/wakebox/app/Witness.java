package com.wakebox.app;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Callable;

/** Other devices on the home network: when several vanish together while the router answers, power was probably cut. */
class Witness {
    static List<String> alive(List<String> ips) {
        ExecutorService ex = Executors.newFixedThreadPool(24);
        List<Future<Boolean>> f = new ArrayList<Future<Boolean>>();
        for (final String ip : ips) {
            f.add(ex.submit(new Callable<Boolean>() {
                public Boolean call() {
                    return Discover.aliveFast(ip);
                }
            }));
        }
        List<String> out = new ArrayList<String>();
        for (int i = 0; i < ips.size(); i++) {
            try {
                if (f.get(i).get()) out.add(ips.get(i));
            } catch (Exception e) {
                // counts as not answering
            }
        }
        ex.shutdown();
        return out;
    }

    static String router(String pcIp) {
        return pcIp.substring(0, pcIp.lastIndexOf('.') + 1) + "1";
    }

    /** Devices that answered two scans in a row (router and the PC itself left out). */
    static List<String> find(String pcIp) {
        String pre = pcIp.substring(0, pcIp.lastIndexOf('.') + 1);
        List<String> all = new ArrayList<String>();
        for (int i = 2; i < 255; i++) if (!(pre + i).equals(pcIp)) all.add(pre + i);
        return alive(alive(all));
    }

    static List<String> missing(List<String> w) {
        List<String> m = new ArrayList<String>(w);
        m.removeAll(alive(w));
        return m;
    }
}
