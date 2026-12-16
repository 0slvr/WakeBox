package com.wakebox.app;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

/**
 * One scheduled wake: a computer, the days of the week, a time of day and an on/off switch.
 * The list is kept on the home box (it runs there, so the phone can be off) and edited from the phone.
 * The time is the home box's own clock.
 *
 * Wire / storage format:  mac,days,HHMM,on;mac,days,HHMM,on   ("" or "-" for an empty list)
 *   mac  = 12 hex digits, no separators
 *   days = bit mask, bit 0 = Sunday ... bit 6 = Saturday (Calendar.DAY_OF_WEEK - 1)
 *   on   = 1 or 0
 */
public class Schedule {
    public static final int MAX = 12;
    public static final int ALL_DAYS = 0x7F;

    public String mac = "";
    public int days = ALL_DAYS;
    public int hour = 8;
    public int minute = 0;
    public boolean on = true;

    public Schedule() {
    }

    public Schedule(String mac, int days, int hour, int minute, boolean on) {
        this.mac = mac;
        this.days = days & ALL_DAYS;
        this.hour = hour;
        this.minute = minute;
        this.on = on;
    }

    public Schedule copy() {
        return new Schedule(mac, days, hour, minute, on);
    }

    /** dayOfWeek as Calendar.DAY_OF_WEEK (1 = Sunday ... 7 = Saturday). */
    public boolean runsOn(int dayOfWeek) {
        return ((days >> (dayOfWeek - 1)) & 1) == 1;
    }

    /** True when the given moment is exactly this schedule's day and minute. */
    public boolean matches(Calendar c) {
        return on && c.get(Calendar.HOUR_OF_DAY) == hour && c.get(Calendar.MINUTE) == minute
                && runsOn(c.get(Calendar.DAY_OF_WEEK));
    }

    /** 24-hour time like 07:30 (always Latin digits, whatever the app language). */
    public String timeStr() {
        return String.format(Locale.US, "%02d:%02d", hour, minute);
    }

    public static String encode(List<Schedule> list) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size() && i < MAX; i++) {
            Schedule s = list.get(i);
            if (sb.length() > 0) sb.append(';');
            sb.append(s.mac.replace(":", "")).append(',')
                    .append(s.days & ALL_DAYS).append(',')
                    .append(String.format(Locale.US, "%02d%02d", s.hour, s.minute)).append(',')
                    .append(s.on ? '1' : '0');
        }
        return sb.toString();
    }

    /** Reads the format above; anything that does not make sense (bad MAC, no days, bad time) is dropped. */
    public static List<Schedule> decode(String text) {
        ArrayList<Schedule> out = new ArrayList<Schedule>();
        if (text == null || text.length() == 0 || "-".equals(text)) return out;
        String[] items = text.split(";");
        for (int i = 0; i < items.length && out.size() < MAX; i++) {
            String[] f = items[i].split(",", -1);
            if (f.length < 4) continue;
            String mac = Wol.normalize(f[0]);
            if (mac == null) continue;
            try {
                int days = Integer.parseInt(f[1].trim()) & ALL_DAYS;
                String t = f[2].trim();
                if (t.length() != 4 || days == 0) continue;
                int h = Integer.parseInt(t.substring(0, 2));
                int m = Integer.parseInt(t.substring(2, 4));
                if (h < 0 || h > 23 || m < 0 || m > 59) continue;
                out.add(new Schedule(mac, days, h, m, "1".equals(f[3].trim())));
            } catch (NumberFormatException e) {
                // skip this entry
            }
        }
        return out;
    }
}
