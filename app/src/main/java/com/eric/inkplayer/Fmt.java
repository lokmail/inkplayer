package com.eric.inkplayer;

import java.util.Calendar;
import java.util.Locale;

public final class Fmt {
    private Fmt() {}

    public static String time(long ms) {
        long s = Math.max(0, ms / 1000);
        long h = s / 3600, m = (s % 3600) / 60, ss = s % 60;
        if (h > 0) {
            return String.format(Locale.US, "%d:%02d:%02d", h, m, ss);
        }
        return String.format(Locale.US, "%d:%02d", m, ss);
    }

    public static String signed(long deltaMs) {
        String sign = deltaMs < 0 ? "−" : "+";
        return sign + time(Math.abs(deltaMs));
    }

    /** 今天 / 昨天 / M月D日 + 时间 */
    public static String when(long ts, long now) {
        Calendar a = Calendar.getInstance();
        a.setTimeInMillis(ts);
        Calendar b = Calendar.getInstance();
        b.setTimeInMillis(now);
        int da = a.get(Calendar.YEAR) * 366 + a.get(Calendar.DAY_OF_YEAR);
        int db = b.get(Calendar.YEAR) * 366 + b.get(Calendar.DAY_OF_YEAR);
        String hm = String.format(Locale.US, "%02d:%02d", a.get(Calendar.HOUR_OF_DAY), a.get(Calendar.MINUTE));
        if (da == db) {
            return "今天 " + hm;
        }
        if (db - da == 1 || (a.get(Calendar.YEAR) != b.get(Calendar.YEAR) && isYesterday(a, b))) {
            return "昨天 " + hm;
        }
        return (a.get(Calendar.MONTH) + 1) + "月" + a.get(Calendar.DAY_OF_MONTH) + "日 " + hm;
    }

    private static boolean isYesterday(Calendar a, Calendar b) {
        Calendar y = (Calendar) b.clone();
        y.add(Calendar.DAY_OF_YEAR, -1);
        return y.get(Calendar.YEAR) == a.get(Calendar.YEAR) && y.get(Calendar.DAY_OF_YEAR) == a.get(Calendar.DAY_OF_YEAR);
    }

    /** 跨度的简短说明：整数分钟（至少 1 分钟），如 "15 分钟"。 */
    public static String spanMinutes(long ms) {
        long m = Math.max(1, Math.round(ms / 60000.0));
        return m + " 分钟";
    }
}
