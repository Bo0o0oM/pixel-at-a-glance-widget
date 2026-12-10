package com.lava.ataglance;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.app.job.JobInfo.TriggerContentUri;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.provider.Settings;
import android.text.format.DateFormat;
import android.view.View;
import android.widget.RemoteViews;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

public class AtAGlanceWidgetProvider extends AppWidgetProvider {
    static final int JOB_ID_CALENDAR_A = 1001;
    static final int JOB_ID_CALENDAR_B = 1004;
    static final int JOB_ID_BOUNDARY_A = 1002;
    static final int JOB_ID_BOUNDARY_B = 1003;
    static final String ACTION_BOUNDARY_REFRESH = "com.lava.ataglance.ACTION_BOUNDARY_REFRESH";
    static final int REPAIR_OK_ALREADY_ACTIVE = 0;
    static final int REPAIR_OK_REBOUND = 1;
    static final int REPAIR_NEEDS_PERMISSION = 2;
    private static final int REQ_BOUNDARY_ALARM = 2001;
    private static final long MAX_ALARM_INTERVAL_MS = 30L * 60_000L;
    private static final String PERM_READ_CALENDAR = "android.permission.READ_CALENDAR";
    private static final String PERM_WRITE_SECURE_SETTINGS = "android.permission.WRITE_SECURE_SETTINGS";
    private static final String SETTING_SEARCH_PROVIDER = "SEARCH_PROVIDER_PACKAGE_NAME";
    private static final String PKG_CALENDAR = "com.google.android.calendar";
    private static final long ONE_DAY_MS = 86_400_000L;

    static final class EventDisplay {
        final long eventId;
        final long beginMs;
        final long endMs;
        final String summary;

        EventDisplay(long eventId, long beginMs, long endMs, String summary) {
            this.eventId = eventId;
            this.beginMs = beginMs;
            this.endMs = endMs;
            this.summary = summary;
        }
    }

    static final class CalendarQueryResult {
        final EventDisplay event;
        final long nextRefreshAtMs;

        CalendarQueryResult(EventDisplay event, long nextRefreshAtMs) {
            this.event = event;
            this.nextRefreshAtMs = nextRefreshAtMs;
        }
    }

    static final class TimeOfDayInfo {
        final int iconResId;
        final String contentDesc;
        final long nextTransitionMs;

        TimeOfDayInfo(int iconResId, String contentDesc, long nextTransitionMs) {
            this.iconResId = iconResId;
            this.contentDesc = contentDesc;
            this.nextTransitionMs = nextTransitionMs;
        }
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        super.onReceive(context, intent);
        if (intent == null) {
            return;
        }
        String action = intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(action)
                || Intent.ACTION_TIME_CHANGED.equals(action)
                || Intent.ACTION_TIMEZONE_CHANGED.equals(action)
                || Intent.ACTION_DATE_CHANGED.equals(action)
                || Intent.ACTION_LOCALE_CHANGED.equals(action)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)
                || ACTION_BOUNDARY_REFRESH.equals(action)) {
            repairAndRefresh(context, false);
        }
    }

    @Override
    public void onEnabled(Context context) {
        super.onEnabled(context);
        long nextBoundaryMs = updateAllWidgetsAndReturnNext(context);
        scheduleNextRefresh(context, nextBoundaryMs, -1);
        scheduleCalendarObserverJob(context, -1);
    }

    @Override
    public void onDisabled(Context context) {
        super.onDisabled(context);
        AlarmManager am = context.getSystemService(AlarmManager.class);
        if (am != null) {
            am.cancel(buildBoundaryAlarmPendingIntent(context));
        }
        JobScheduler scheduler = context.getSystemService(JobScheduler.class);
        if (scheduler != null) {
            scheduler.cancel(JOB_ID_CALENDAR_A);
            scheduler.cancel(JOB_ID_CALENDAR_B);
            scheduler.cancel(JOB_ID_BOUNDARY_A);
            scheduler.cancel(JOB_ID_BOUNDARY_B);
        }
    }

    @Override
    public void onUpdate(Context context, AppWidgetManager appWidgetManager, int[] appWidgetIds) {
        ensureSearchProvider(context);
        long nextBoundaryMs = updateWidgets(context, appWidgetManager, appWidgetIds);
        scheduleNextRefresh(context, nextBoundaryMs, -1);
        scheduleCalendarObserverJob(context, -1);
    }

    static boolean isSearchProviderActive(Context context) {
        try {
            String current = Settings.Global.getString(
                    context.getContentResolver(), SETTING_SEARCH_PROVIDER);
            return context.getPackageName().equals(current);
        } catch (Throwable ignored) {
            return false;
        }
    }

    static boolean hasWriteSecureSettings(Context context) {
        return context.checkSelfPermission(PERM_WRITE_SECURE_SETTINGS)
                == PackageManager.PERMISSION_GRANTED;
    }

    static int getBoundWidgetCount(Context context) {
        AppWidgetManager mgr = AppWidgetManager.getInstance(context);
        if (mgr == null) {
            return 0;
        }
        int[] ids = mgr.getAppWidgetIds(new ComponentName(context, AtAGlanceWidgetProvider.class));
        return (ids != null) ? ids.length : 0;
    }

    static boolean ensureSearchProvider(Context context) {
        if (isSearchProviderActive(context)) {
            return false;
        }
        if (!hasWriteSecureSettings(context)) {
            return false;
        }
        try {
            Settings.Global.putString(
                    context.getContentResolver(), SETTING_SEARCH_PROVIDER, context.getPackageName());
            return isSearchProviderActive(context);
        } catch (Throwable ignored) {
            return false;
        }
    }

    static void triggerQsbRebind(Context context) {
        try {
            final Context appCtx = context.getApplicationContext();
            final PackageManager pm = appCtx.getPackageManager();
            final ComponentName trigger = new ComponentName(appCtx, QsbRebindTriggerReceiver.class);
            int curState = pm.getComponentEnabledSetting(trigger);
            int nextState = (curState == PackageManager.COMPONENT_ENABLED_STATE_ENABLED)
                    ? PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                    : PackageManager.COMPONENT_ENABLED_STATE_ENABLED;
            pm.setComponentEnabledSetting(
                    trigger,
                    nextState,
                    PackageManager.DONT_KILL_APP
            );
        } catch (Throwable ignored) {
        }
    }

    static int repairAndRefresh(Context context, boolean forceRebind) {
        boolean restored = ensureSearchProvider(context);
        boolean active = isSearchProviderActive(context);
        boolean needsRebind = restored || forceRebind || (active && getBoundWidgetCount(context) == 0);
        if (needsRebind) {
            triggerQsbRebind(context);
        }
        long nextBoundaryMs = updateAllWidgetsAndReturnNext(context);
        scheduleNextRefresh(context, nextBoundaryMs, -1);
        scheduleCalendarObserverJob(context, -1);
        if (!active) {
            return REPAIR_NEEDS_PERMISSION;
        }
        return needsRebind ? REPAIR_OK_REBOUND : REPAIR_OK_ALREADY_ACTIVE;
    }

    static long updateAllWidgetsAndReturnNext(Context context) {
        AppWidgetManager mgr = AppWidgetManager.getInstance(context);
        if (mgr == null) {
            return System.currentTimeMillis() + MAX_ALARM_INTERVAL_MS;
        }
        int[] ids = mgr.getAppWidgetIds(new ComponentName(context, AtAGlanceWidgetProvider.class));
        if (ids != null && ids.length > 0) {
            return updateWidgets(context, mgr, ids);
        }
        return System.currentTimeMillis() + MAX_ALARM_INTERVAL_MS;
    }

    static String formatDateHeadline(long nowMs) {
        Locale loc = Locale.getDefault();
        Date nowDate = new Date(nowMs);
        String month = new SimpleDateFormat("MMMM", loc).format(nowDate);
        String weekday = new SimpleDateFormat("EEEE", loc).format(nowDate);
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(nowMs);
        int day = cal.get(Calendar.DAY_OF_MONTH);
        return day + getOrdinalSuffix(day) + " " + month + ", " + weekday;
    }

    private static final double DELTA_T_MS = 69_200.0;
    private static final double MEAN_ELONGATION_DEG_PER_DAY = 360.0 / 29.530588853;
    private static final double[] MOON_PHASE_MAX_DEG = {
            13.5, 76.5, 103.5, 166.5, 193.5, 256.5, 283.5, 346.5
    };
    private static final int[] MOON_PHASE_ICONS = {
            R.drawable.ic_tod_moon_new,
            R.drawable.ic_tod_moon_waxing_crescent,
            R.drawable.ic_tod_moon_first_quarter,
            R.drawable.ic_tod_moon_waxing_gibbous,
            R.drawable.ic_tod_moon_full,
            R.drawable.ic_tod_moon_waning_gibbous,
            R.drawable.ic_tod_moon_last_quarter,
            R.drawable.ic_tod_moon_waning_crescent
    };
    private static final String[] MOON_PHASE_LABELS = {
            "Night · New Moon",
            "Night · Waxing Crescent",
            "Night · First Quarter",
            "Night · Waxing Gibbous",
            "Night · Full Moon",
            "Night · Waning Gibbous",
            "Night · Last Quarter",
            "Night · Waning Crescent"
    };

    static TimeOfDayInfo getTimeOfDayInfo(long nowMs) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(nowMs);
        int minuteOfDay = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE);
        if (minuteOfDay >= 300 && minuteOfDay < 450) {
            return new TimeOfDayInfo(
                    R.drawable.ic_tod_sunrise,
                    "Sunrise",
                    buildLocalTimeMs(cal, 0, 7, 30)
            );
        }
        if (minuteOfDay >= 450 && minuteOfDay < 660) {
            return new TimeOfDayInfo(
                    R.drawable.ic_tod_sun_morning,
                    "Morning sun",
                    buildLocalTimeMs(cal, 0, 11, 0)
            );
        }
        if (minuteOfDay >= 660 && minuteOfDay < 870) {
            return new TimeOfDayInfo(
                    R.drawable.ic_tod_sun_noon,
                    "Noon bright sun",
                    buildLocalTimeMs(cal, 0, 14, 30)
            );
        }
        if (minuteOfDay >= 870 && minuteOfDay < 990) {
            return new TimeOfDayInfo(
                    R.drawable.ic_tod_sun_afternoon,
                    "Afternoon sun",
                    buildLocalTimeMs(cal, 0, 16, 30)
            );
        }
        if (minuteOfDay >= 990 && minuteOfDay < 1095) {
            return new TimeOfDayInfo(
                    R.drawable.ic_tod_sunset,
                    "Sunset",
                    buildLocalTimeMs(cal, 0, 18, 15)
            );
        }

        boolean beforeMidnight = (minuteOfDay >= 1095);
        long nextClockBoundary = buildLocalTimeMs(cal, beforeMidnight ? 1 : 0, beforeMidnight ? 0 : 5, 0);
        double elongDeg = computeLunarElongationDeg(nowMs);
        int phaseIndex = getMoonPhaseIndex(elongDeg);
        long nextMoonBoundary = estimateNextMoonPhaseTransitionMs(nowMs, elongDeg, phaseIndex);
        return new TimeOfDayInfo(
                MOON_PHASE_ICONS[phaseIndex],
                MOON_PHASE_LABELS[phaseIndex],
                Math.min(nextClockBoundary, nextMoonBoundary)
        );
    }

    /**
     * Computes Sun-Moon true ecliptic elongation (0..360 deg) via Jean Meeus
     * Astronomical Algorithms (Ch. 25 solar longitude + Ch. 47 ELP-2000/82 principal terms).
     */
    static double computeLunarElongationDeg(long epochMs) {
        double jdTD = (epochMs + DELTA_T_MS) / 86_400_000.0 + 2440587.5;
        double t = (jdTD - 2451545.0) / 36525.0;
        double t2 = t * t;
        double t3 = t2 * t;
        double t4 = t3 * t;

        double sunL0 = normalizeDeg(280.46646 + 36000.76983 * t + 0.0003032 * t2);
        double sunM = normalizeDeg(357.5291092 + 35999.0502909 * t - 0.0001536 * t2 + t3 / 24490000.0);
        double sunMRad = Math.toRadians(sunM);
        double sunC = (1.914602 - 0.004817 * t - 0.000014 * t2) * Math.sin(sunMRad)
                + (0.019993 - 0.000101 * t) * Math.sin(2.0 * sunMRad)
                + 0.000289 * Math.sin(3.0 * sunMRad);
        double sunLon = normalizeDeg(sunL0 + sunC);

        double moonLp = normalizeDeg(218.3164477 + 481267.88123421 * t - 0.0015786 * t2 + t3 / 538841.0 - t4 / 65194000.0);
        double moonD = normalizeDeg(297.8501921 + 445267.1114034 * t - 0.0018819 * t2 + t3 / 545868.0 - t4 / 113065000.0);
        double moonMp = normalizeDeg(134.9633964 + 477198.8675055 * t + 0.0087414 * t2 + t3 / 69699.0 - t4 / 14712000.0);
        double moonF = normalizeDeg(93.2720950 + 483202.0175233 * t - 0.0036539 * t2 - t3 / 3526000.0 + t4 / 863310000.0);

        double dRad = Math.toRadians(moonD);
        double mpRad = Math.toRadians(moonMp);
        double fRad = Math.toRadians(moonF);
        double eFactor = 1.0 - 0.002516 * t - 0.0000074 * t2;

        double sumL = 6288774.0 * Math.sin(mpRad)
                + 1274027.0 * Math.sin(2.0 * dRad - mpRad)
                + 658314.0 * Math.sin(2.0 * dRad)
                + 213618.0 * Math.sin(2.0 * mpRad)
                - 185116.0 * eFactor * Math.sin(sunMRad)
                - 114332.0 * Math.sin(2.0 * fRad)
                + 58793.0 * Math.sin(2.0 * dRad - 2.0 * mpRad)
                + 57066.0 * eFactor * Math.sin(2.0 * dRad - sunMRad - mpRad)
                + 53322.0 * Math.sin(2.0 * dRad + mpRad)
                + 45758.0 * eFactor * Math.sin(2.0 * dRad - sunMRad);

        double moonLon = normalizeDeg(moonLp + sumL / 1_000_000.0);
        return normalizeDeg(moonLon - sunLon);
    }

    static String getMoonPhaseName(int phaseIndex) {
        return MOON_PHASE_LABELS[phaseIndex].replace("Night · ", "");
    }

    static int getMoonPhaseIndex(double elongDeg) {
        if (elongDeg >= MOON_PHASE_MAX_DEG[7] || elongDeg < MOON_PHASE_MAX_DEG[0]) {
            return 0;
        }
        for (int i = 1; i < MOON_PHASE_MAX_DEG.length; i++) {
            if (elongDeg < MOON_PHASE_MAX_DEG[i]) {
                return i;
            }
        }
        return 0;
    }

    private static long estimateNextMoonPhaseTransitionMs(long nowMs, double elongDeg, int phaseIndex) {
        double nextEdgeDeg = MOON_PHASE_MAX_DEG[phaseIndex];
        double deltaDeg = normalizeDeg(nextEdgeDeg - elongDeg);
        if (deltaDeg < 0.05) {
            deltaDeg = 0.05;
        }
        long msToEdge = (long) ((deltaDeg / MEAN_ELONGATION_DEG_PER_DAY) * ONE_DAY_MS);
        return nowMs + Math.max(300_000L, Math.min(ONE_DAY_MS, msToEdge + 60_000L));
    }

    private static double normalizeDeg(double deg) {
        double r = deg % 360.0;
        return r < 0.0 ? r + 360.0 : r;
    }

    private static long buildLocalTimeMs(Calendar base, int addDays, int hour, int minute) {
        Calendar target = (Calendar) base.clone();
        if (addDays != 0) {
            target.add(Calendar.DAY_OF_YEAR, addDays);
        }
        target.set(Calendar.HOUR_OF_DAY, hour);
        target.set(Calendar.MINUTE, minute);
        target.set(Calendar.SECOND, 2);
        target.set(Calendar.MILLISECOND, 0);
        return target.getTimeInMillis();
    }

    private static String getOrdinalSuffix(int day) {
        if (day >= 11 && day <= 13) {
            return "th";
        }
        switch (day % 10) {
            case 1:
                return "st";
            case 2:
                return "nd";
            case 3:
                return "rd";
            default:
                return "th";
        }
    }

    private static long updateWidgets(Context context, AppWidgetManager mgr, int[] appWidgetIds) {
        long now = System.currentTimeMillis();
        String dateText = formatDateHeadline(now);
        TimeOfDayInfo tod = getTimeOfDayInfo(now);
        CalendarQueryResult result = queryNextEvent(context, now);
        PendingIntent calendarPi = buildAppLaunchPendingIntent(context, PKG_CALENDAR, 10);
        PendingIntent eventPi = result.event != null
                ? buildEventPendingIntent(context, result.event)
                : calendarPi;

        for (int appWidgetId : appWidgetIds) {
            RemoteViews rv = new RemoteViews(context.getPackageName(), R.layout.at_a_glance_widget);
            rv.setTextViewText(R.id.date_text, dateText);
            rv.setImageViewResource(R.id.time_icon, tod.iconResId);
            rv.setContentDescription(R.id.time_icon, tod.contentDesc);
            if (calendarPi != null) {
                rv.setOnClickPendingIntent(R.id.date_text, calendarPi);
            }
            if (result.event != null) {
                rv.setViewVisibility(R.id.event_row, View.VISIBLE);
                rv.setTextViewText(R.id.event_text, result.event.summary);
                if (eventPi != null) {
                    rv.setOnClickPendingIntent(R.id.event_row, eventPi);
                }
            } else {
                rv.setViewVisibility(R.id.event_row, View.GONE);
            }
            mgr.updateAppWidget(appWidgetId, rv);
        }

        return Math.min(tod.nextTransitionMs, result.nextRefreshAtMs);
    }

    private static PendingIntent buildAppLaunchPendingIntent(Context context, String pkg, int reqCode) {
        Intent launch = context.getPackageManager().getLaunchIntentForPackage(pkg);
        if (launch == null) {
            return null;
        }
        return PendingIntent.getActivity(
                context,
                reqCode,
                launch,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
    }

    private static PendingIntent buildEventPendingIntent(Context context, EventDisplay event) {
        try {
            Uri uri = ContentUris.withAppendedId(Uri.parse("content://com.android.calendar/events"), event.eventId);
            Intent intent = new Intent(Intent.ACTION_VIEW, uri);
            intent.setPackage(PKG_CALENDAR);
            intent.putExtra("beginTime", event.beginMs);
            intent.putExtra("endTime", event.endMs);
            return PendingIntent.getActivity(
                    context,
                    12,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
            );
        } catch (Throwable ignored) {
            return buildAppLaunchPendingIntent(context, PKG_CALENDAR, 12);
        }
    }

    static CalendarQueryResult queryNextEvent(Context context, long now) {
        long nextMidnight = getNextLocalMidnight(now);
        long nextRefreshAt = nextMidnight;

        if (context.checkSelfPermission(PERM_READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            return new CalendarQueryResult(null, nextRefreshAt);
        }

        long localTodayUtcStart = getLocalDayStartInUtc(now);
        long queryStart = now - ONE_DAY_MS;
        long queryEnd = now + ONE_DAY_MS;

        Uri.Builder builder = Uri.parse("content://com.android.calendar/instances/when").buildUpon();
        ContentUris.appendId(builder, queryStart);
        ContentUris.appendId(builder, queryEnd);

        String[] projection = new String[] {
                "event_id", "title", "begin", "end", "allDay", "selfAttendeeStatus"
        };
        String selection = "visible = 1 AND selfAttendeeStatus != 2";

        EventDisplay ongoingTimed = null;
        EventDisplay upcomingTimed = null;
        EventDisplay todayAllDay = null;

        Cursor c = null;
        try {
            ContentResolver cr = context.getContentResolver();
            c = cr.query(builder.build(), projection, selection, null, "begin ASC, allDay ASC");
            if (c != null) {
                while (c.moveToNext()) {
                    long eventId = c.getLong(0);
                    String rawTitle = c.getString(1);
                    long begin = c.getLong(2);
                    long end = c.getLong(3);
                    int allDay = c.getInt(4);

                    String title = (rawTitle != null && !rawTitle.trim().isEmpty())
                            ? rawTitle.trim()
                            : "Calendar event";

                    if (allDay == 1) {
                        if (begin <= localTodayUtcStart && end > localTodayUtcStart && todayAllDay == null) {
                            todayAllDay = new EventDisplay(eventId, begin, end, "Today \u00B7 " + title);
                        }
                        continue;
                    }

                    if (end <= now) {
                        continue;
                    }
                    if (begin <= now) {
                        if (ongoingTimed == null) {
                            String endLabel = formatTime(context, end);
                            ongoingTimed = new EventDisplay(
                                    eventId, begin, end,
                                    "Now \u2013 " + endLabel + " \u00B7 " + title
                            );
                            if (end < nextRefreshAt) {
                                nextRefreshAt = end;
                            }
                        }
                    } else if (begin <= now + ONE_DAY_MS) {
                        if (upcomingTimed == null) {
                            String prefix = isSameLocalDay(now, begin)
                                    ? formatTime(context, begin)
                                    : "Tomorrow, " + formatTime(context, begin);
                            upcomingTimed = new EventDisplay(
                                    eventId, begin, end,
                                    prefix + " \u00B7 " + title
                            );
                            if (begin < nextRefreshAt) {
                                nextRefreshAt = begin;
                            }
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
            return new CalendarQueryResult(null, nextRefreshAt);
        } finally {
            if (c != null) {
                try {
                    c.close();
                } catch (Throwable ignored) {
                }
            }
        }

        EventDisplay chosen = ongoingTimed != null
                ? ongoingTimed
                : (upcomingTimed != null ? upcomingTimed : todayAllDay);
        return new CalendarQueryResult(chosen, nextRefreshAt);
    }

    private static String formatTime(Context context, long timeMs) {
        String pattern = DateFormat.is24HourFormat(context) ? "HH:mm" : "h:mm a";
        return new SimpleDateFormat(pattern, Locale.getDefault()).format(new Date(timeMs));
    }

    private static long getNextLocalMidnight(long now) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(now);
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 1);
        cal.set(Calendar.MILLISECOND, 0);
        cal.add(Calendar.DAY_OF_YEAR, 1);
        return cal.getTimeInMillis();
    }

    private static long getLocalDayStartInUtc(long now) {
        Calendar local = Calendar.getInstance();
        local.setTimeInMillis(now);
        Calendar utc = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        utc.clear();
        utc.set(local.get(Calendar.YEAR), local.get(Calendar.MONTH), local.get(Calendar.DAY_OF_MONTH), 0, 0, 0);
        return utc.getTimeInMillis();
    }

    private static boolean isSameLocalDay(long msA, long msB) {
        Calendar a = Calendar.getInstance();
        a.setTimeInMillis(msA);
        Calendar b = Calendar.getInstance();
        b.setTimeInMillis(msB);
        return a.get(Calendar.YEAR) == b.get(Calendar.YEAR)
                && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR);
    }

    static void scheduleNextRefresh(Context context, long targetMs, int runningJobId) {
        scheduleBoundaryAlarm(context, targetMs);
        scheduleBoundaryRefreshJob(context, targetMs, runningJobId);
    }

    private static PendingIntent buildBoundaryAlarmPendingIntent(Context context) {
        Intent intent = new Intent(context, AtAGlanceWidgetProvider.class);
        intent.setAction(ACTION_BOUNDARY_REFRESH);
        return PendingIntent.getBroadcast(
                context,
                REQ_BOUNDARY_ALARM,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
    }

    private static void scheduleBoundaryAlarm(Context context, long targetMs) {
        try {
            AlarmManager am = context.getSystemService(AlarmManager.class);
            if (am == null) {
                return;
            }
            long now = System.currentTimeMillis();
            long triggerAt = Math.max(now + 5_000L, Math.min(targetMs, now + MAX_ALARM_INTERVAL_MS));
            PendingIntent pi = buildBoundaryAlarmPendingIntent(context);
            if (am.canScheduleExactAlarms()) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi);
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi);
            }
        } catch (Throwable ignored) {
        }
    }

    static void scheduleCalendarObserverJob(Context context, int runningJobId) {
        try {
            JobScheduler scheduler = context.getSystemService(JobScheduler.class);
            if (scheduler == null) {
                return;
            }
            int activeCalId = (runningJobId == JOB_ID_CALENDAR_A || runningJobId == JOB_ID_CALENDAR_B)
                    ? runningJobId : -1;
            int targetId = (activeCalId == JOB_ID_CALENDAR_A) ? JOB_ID_CALENDAR_B : JOB_ID_CALENDAR_A;
            int otherId = (targetId == JOB_ID_CALENDAR_A) ? JOB_ID_CALENDAR_B : JOB_ID_CALENDAR_A;
            if (activeCalId == -1) {
                scheduler.cancel(otherId);
            }
            JobInfo info = new JobInfo.Builder(
                    targetId,
                    new ComponentName(context, CalendarSyncJobService.class)
            )
                    .addTriggerContentUri(new TriggerContentUri(
                            Uri.parse("content://com.android.calendar/events"),
                            TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS))
                    .addTriggerContentUri(new TriggerContentUri(
                            Uri.parse("content://com.android.calendar/instances/when"),
                            TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS))
                    .setTriggerContentUpdateDelay(500L)
                    .setTriggerContentMaxDelay(2000L)
                    .build();
            scheduler.schedule(info);
        } catch (Throwable ignored) {
        }
    }

    private static void scheduleBoundaryRefreshJob(Context context, long targetMs, int runningJobId) {
        try {
            JobScheduler scheduler = context.getSystemService(JobScheduler.class);
            if (scheduler == null) {
                return;
            }
            int activeBoundaryId = (runningJobId == JOB_ID_BOUNDARY_A || runningJobId == JOB_ID_BOUNDARY_B)
                    ? runningJobId : -1;
            int targetId = (activeBoundaryId == JOB_ID_BOUNDARY_A) ? JOB_ID_BOUNDARY_B : JOB_ID_BOUNDARY_A;
            int otherId = (targetId == JOB_ID_BOUNDARY_A) ? JOB_ID_BOUNDARY_B : JOB_ID_BOUNDARY_A;
            if (activeBoundaryId == -1) {
                scheduler.cancel(otherId);
            }
            long now = System.currentTimeMillis();
            long delay = Math.max(5_000L, Math.min(targetMs - now, MAX_ALARM_INTERVAL_MS));
            JobInfo info = new JobInfo.Builder(
                    targetId,
                    new ComponentName(context, CalendarSyncJobService.class)
            )
                    .setMinimumLatency(delay)
                    .setOverrideDeadline(delay + 30_000L)
                    .build();
            scheduler.schedule(info);
        } catch (Throwable ignored) {
        }
    }
}