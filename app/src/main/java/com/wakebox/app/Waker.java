package com.wakebox.app;

import android.content.Context;

/** Everything the phone says to the always-on box (wake, fetch MAC, save MAC) and how it understands the replies. */
public class Waker {

    public static class Outcome {
        public boolean ok;
        public String msg = "";
    }

    private static String newId() {
        return Integer.toString((int) (Math.random() * Integer.MAX_VALUE), 36);
    }

    /** Send the wake command and wait for the box to confirm. Blocking (up to ~15 s). */
    public static Outcome wake(Context c, Prefs p) {
        Outcome o = new Outcome();
        String mac = p.mac();
        if (mac.length() == 0) {
            o.msg = "اكتب عنوان MAC أولاً";
            return o;
        }
        String id = newId();
        Net.Res r = Net.publish(c, p.server(), p.topic(), "WAKE|" + mac + "|" + id);
        if (!r.ok) {
            AppLog.add(c, "تشغيل " + id + ": فشل إرسال الأمر - " + r.reason());
            o.msg = "✗ لم يصل الأمر: " + r.reason();
            return o;
        }
        AppLog.add(c, "تشغيل " + id + ": وصل الأمر للسيرفر، بانتظار رد الـcbox...");
        String rep = Net.waitFor(c, p, r.id, "ACK|" + id + "|", 15);
        if (rep == null) {
            AppLog.add(c, "تشغيل " + id + ": الـcbox لم يرد خلال 15 ثانية");
            o.msg = "⚠ وصل الأمر للإنترنت لكن الـcbox لم يرد. تأكد أنه شغّال ومتصل بالإنترنت وأن تطبيق WakeBox مفتوح عليه بنفس الحساب.";
            return o;
        }
        String[] a = rep.split("\\|");
        int sent = 0;
        try {
            sent = Integer.parseInt(a[2]);
        } catch (Exception e) {
            // stays 0
        }
        if (sent > 0) {
            AppLog.add(c, "تشغيل " + id + ": الـcbox استلم وأرسل " + sent + " حزمة");
            o.ok = true;
            o.msg = "✓ الـcbox استلم الأمر وأرسل إشارة التشغيل. إذا لم تشتغل الحاسبة فالمشكلة في الحاسبة نفسها (عنوان MAC أو إعدادات BIOS أو كرت الشبكة). جرّب «فحص التشغيل» وأنت في البيت.";
        } else {
            AppLog.add(c, "تشغيل " + id + ": الـcbox استلم لكنه فشل بإرسال الإشارة (" + rep + ")");
            o.msg = "⚠ الـcbox استلم الأمر لكنه لم يستطع إرسال الإشارة على شبكته. تأكد أنه متصل بالراوتر، وأن MAC صحيح.";
        }
        return o;
    }

    /** Ask the box which MAC is saved for this account. Returns the MAC, or null. Blocking. */
    public static String fetchMac(Context c, Prefs p) {
        String id = newId();
        Net.Res r = Net.publish(c, p.server(), p.topic(), "GETMAC|" + id);
        if (!r.ok) {
            AppLog.add(c, "جلب MAC: فشل - " + r.reason());
            return null;
        }
        String rep = Net.waitFor(c, p, r.id, "MAC|" + id + "|", 12);
        if (rep == null) {
            AppLog.add(c, "جلب MAC: الـcbox لم يرد");
            return null;
        }
        String[] a = rep.split("\\|");
        if (a.length < 3) return null;
        String m = Wol.normalize(a[2]);
        AppLog.add(c, m != null ? "جلب MAC: تم من الحساب" : "جلب MAC: لا يوجد MAC محفوظ في الحساب");
        return m;
    }

    /** Save the MAC on the box so any phone with the same account can fetch it. Blocking. */
    public static Outcome linkMac(Context c, Prefs p, String mac) {
        Outcome o = new Outcome();
        String id = newId();
        Net.Res r = Net.publish(c, p.server(), p.topic(), "SETMAC|" + mac + "|" + id);
        if (!r.ok) {
            AppLog.add(c, "ربط MAC: فشل - " + r.reason());
            return o;
        }
        String rep = Net.waitFor(c, p, r.id, "ACK|" + id + "|", 12);
        o.ok = rep != null && rep.endsWith("|set");
        AppLog.add(c, o.ok ? "ربط MAC بالحساب: تم ✓" : "ربط MAC بالحساب: الـcbox لم يرد");
        return o;
    }
}
