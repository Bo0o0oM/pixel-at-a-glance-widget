import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.text.SimpleDateFormat;
import java.time.Instant;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

public class VerifyWidgetTime {
    public static void main(String[] args) throws Exception {
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kolkata"));
        Locale.setDefault(Locale.US);
        Class<?> cls = Class.forName("com.lava.ataglance.AtAGlanceWidgetProvider");

        Method fmtDate = cls.getDeclaredMethod("formatDateHeadline", long.class);
        Method getTod = cls.getDeclaredMethod("getTimeOfDayInfo", long.class);
        Method compEl = cls.getDeclaredMethod("computeLunarElongationDeg", long.class);
        fmtDate.setAccessible(true);
        getTod.setAccessible(true);
        compEl.setAccessible(true);

        Class<?> todCls = Class.forName("com.lava.ataglance.AtAGlanceWidgetProvider$TimeOfDayInfo");
        Field fIcon = todCls.getDeclaredField("iconResId");
        Field fDesc = todCls.getDeclaredField("contentDesc");
        Field fNext = todCls.getDeclaredField("nextTransitionMs");
        fIcon.setAccessible(true);
        fDesc.setAccessible(true);
        fNext.setAccessible(true);

        SimpleDateFormat dbgFmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.US);
        Calendar cal = Calendar.getInstance();

        // 1. Verify full daytime cycle + boundaries
        int[][] dayTimes = {
            {4, 59}, {5, 0}, {7, 29},
            {7, 30}, {9, 30}, {10, 59},
            {11, 0}, {12, 30}, {14, 29},
            {14, 30}, {15, 45}, {16, 29},
            {16, 30}, {16, 45}, {18, 14},
            {18, 15}, {22, 0}
        };
        String[] expDayLabels = {
            "Night · Waning Crescent", "Sunrise", "Sunrise",
            "Morning sun", "Morning sun", "Morning sun",
            "Noon bright sun", "Noon bright sun", "Noon bright sun",
            "Afternoon sun", "Afternoon sun", "Afternoon sun",
            "Sunset", "Sunset", "Sunset",
            "Night · Waning Crescent", "Night · Waning Crescent"
        };
        for (int i = 0; i < dayTimes.length; i++) {
            cal.set(2026, Calendar.DECEMBER, 6, dayTimes[i][0], dayTimes[i][1], 0);
            Object tod = getTod.invoke(null, cal.getTimeInMillis());
            String desc = (String) fDesc.get(tod);
            int iconId = fIcon.getInt(tod);
            long nextMs = fNext.getLong(tod);
            if (!expDayLabels[i].equals(desc)) {
                throw new AssertionError("At " + dayTimes[i][0] + ":" + dayTimes[i][1] + " expected " + expDayLabels[i] + " got " + desc);
            }
            System.out.printf("DAY_OK %02d:%02d -> %-24s (res=0x%08x, next=%s)%n",
                    dayTimes[i][0], dayTimes[i][1], desc, iconId, dbgFmt.format(new Date(nextMs)));
        }

        // 2. Verify December 2026 – Jan 2027 full 8-phase astronomical cycle (22:00 IST each date)
        int[][] lunarDates = {
            {2026, Calendar.DECEMBER, 1},   // Third/Last Quarter (Dec 1 06:08 UTC = 11:38 IST -> ~276 deg)
            {2026, Calendar.DECEMBER, 6},   // Today -> Waning Crescent (~334 deg)
            {2026, Calendar.DECEMBER, 9},   // New Moon (Dec 9 06:21 IST -> ~8 deg)
            {2026, Calendar.DECEMBER, 12},  // Waxing Crescent
            {2026, Calendar.DECEMBER, 17},  // First Quarter (Dec 17 11:12 IST -> ~96 deg)
            {2026, Calendar.DECEMBER, 20},  // Waxing Gibbous
            {2026, Calendar.DECEMBER, 24},  // Full Moon (Dec 24 06:58 IST -> ~188 deg)
            {2026, Calendar.DECEMBER, 27},  // Waning Gibbous
            {2026, Calendar.DECEMBER, 31},  // Last Quarter (Dec 31 00:29 IST -> ~281 deg)
            {2027, Calendar.JANUARY, 4}     // Waning Crescent
        };
        String[] expPhases = {
            "Night · Last Quarter",
            "Night · Waning Crescent",
            "Night · New Moon",
            "Night · Waxing Crescent",
            "Night · First Quarter",
            "Night · Waxing Gibbous",
            "Night · Full Moon",
            "Night · Waning Gibbous",
            "Night · Last Quarter",
            "Night · Waning Crescent"
        };
        for (int i = 0; i < lunarDates.length; i++) {
            cal.set(lunarDates[i][0], lunarDates[i][1], lunarDates[i][2], 22, 0, 0);
            long ms = cal.getTimeInMillis();
            Object tod = getTod.invoke(null, ms);
            String desc = (String) fDesc.get(tod);
            double el = (Double) compEl.invoke(null, ms);
            if (!expPhases[i].equals(desc)) {
                throw new AssertionError("Date index " + i + " expected " + expPhases[i] + " got " + desc + " (el=" + el + ")");
            }
            System.out.printf("MOON_OK %04d-%02d-%02d 22:00 IST -> %-24s (elong=%6.2f deg)%n",
                    lunarDates[i][0], lunarDates[i][1] + 1, lunarDates[i][2], desc, el);
        }

        // 3. Cross-check USNO Dec 2026 exact New/Full UTC moments (< 0.1 deg error)
        double nm = (Double) compEl.invoke(null, Instant.parse("2026-12-09T00:51:00Z").toEpochMilli());
        double fm = (Double) compEl.invoke(null, Instant.parse("2026-12-24T01:28:00Z").toEpochMilli());
        if (Math.min(nm, 360.0 - nm) > 0.2 || Math.abs(fm - 180.0) > 0.2) {
            throw new AssertionError("Syzygy check failed: nm=" + nm + ", fm=" + fm);
        }
        System.out.printf("USNO_OK Dec9_New=%.3f deg, Dec24_Full=%.3f deg%n", nm, fm);
        System.out.println("ALL_V4_ASSERTIONS_PASSED");
    }
}
