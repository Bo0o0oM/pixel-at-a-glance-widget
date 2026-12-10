package com.lava.ataglance;

import android.app.Activity;
import android.app.AlarmManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.widget.ImageView;
import android.widget.TextView;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class AtAGlanceActivity extends Activity {
    private static final int REQ_CALENDAR = 101;

    private TextView subtitleView;
    private TextView previewDateView;
    private ImageView previewIconView;
    private TextView previewDetailsView;
    private TextView statusView;
    private TextView feedbackView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_at_a_glance);

        subtitleView = findViewById(R.id.subtitle_text);
        previewDateView = findViewById(R.id.preview_date);
        previewIconView = findViewById(R.id.preview_icon);
        previewDetailsView = findViewById(R.id.preview_details);
        statusView = findViewById(R.id.status_text);
        feedbackView = findViewById(R.id.action_feedback);

        findViewById(R.id.btn_reenable).setOnClickListener(v -> runRecovery(true));
        findViewById(R.id.btn_home).setOnClickListener(v -> openHomeScreen());
        findViewById(R.id.btn_permissions).setOnClickListener(v -> fixMissingPermissions());
    }

    @Override
    protected void onResume() {
        super.onResume();
        runRecovery(false);
    }

    private void runRecovery(boolean forceRebind) {
        int result = AtAGlanceWidgetProvider.repairAndRefresh(this, forceRebind);
        renderStatus();
        if (forceRebind) {
            if (result == AtAGlanceWidgetProvider.REPAIR_OK_REBOUND) {
                feedbackView.setText("At a Glance re-enabled and rebound on Launcher3.");
            } else if (result == AtAGlanceWidgetProvider.REPAIR_OK_ALREADY_ACTIVE) {
                feedbackView.setText("Widget refreshed and home screen rebind triggered.");
            } else {
                feedbackView.setText(
                        "SEARCH_PROVIDER_PACKAGE_NAME is unset and WRITE_SECURE_SETTINGS is not granted. "
                                + "Grant via ADB: pm grant com.lava.ataglance android.permission.WRITE_SECURE_SETTINGS"
                );
            }
        }
    }

    private void renderStatus() {
        long now = System.currentTimeMillis();
        String dateText = AtAGlanceWidgetProvider.formatDateHeadline(now);
        AtAGlanceWidgetProvider.TimeOfDayInfo tod = AtAGlanceWidgetProvider.getTimeOfDayInfo(now);
        AtAGlanceWidgetProvider.CalendarQueryResult calRes = AtAGlanceWidgetProvider.queryNextEvent(this, now);
        double elongDeg = AtAGlanceWidgetProvider.computeLunarElongationDeg(now);
        int moonPhaseIdx = AtAGlanceWidgetProvider.getMoonPhaseIndex(elongDeg);

        subtitleView.setText("v5.0 \u00B7 Failsafe & Quick Recovery");
        previewDateView.setText(dateText);
        previewIconView.setImageResource(tod.iconResId);

        String nextStr = new SimpleDateFormat("h:mm a", Locale.getDefault())
                .format(new Date(tod.nextTransitionMs));
        String eventStr = (calRes.event != null) ? calRes.event.summary : "No upcoming events today";
        previewDetailsView.setText(
                tod.contentDesc + " \u00B7 Next switch " + nextStr + "\n"
                        + "Moon: " + AtAGlanceWidgetProvider.getMoonPhaseName(moonPhaseIdx)
                        + String.format(Locale.US, " (%.1f\u00B0)", elongDeg) + "\n"
                        + eventStr
        );

        boolean qsbActive = AtAGlanceWidgetProvider.isSearchProviderActive(this);
        boolean writeSecure = AtAGlanceWidgetProvider.hasWriteSecureSettings(this);
        boolean readCal = checkSelfPermission("android.permission.READ_CALENDAR")
                == PackageManager.PERMISSION_GRANTED;
        AlarmManager am = getSystemService(AlarmManager.class);
        boolean exactAlarm = (am != null && am.canScheduleExactAlarms());
        PowerManager pm = getSystemService(PowerManager.class);
        boolean batteryUnrestricted = (pm != null && pm.isIgnoringBatteryOptimizations(getPackageName()));
        int boundCount = AtAGlanceWidgetProvider.getBoundWidgetCount(this);

        statusView.setText(
                "Launcher QSB slot: " + (qsbActive ? "Active (com.lava.ataglance)" : "MISSING") + "\n"
                        + "Auto-repair permission: " + (writeSecure ? "Granted" : "Not granted") + "\n"
                        + "Bound widget count: " + boundCount + "\n"
                        + "Calendar sync access: " + (readCal ? "Granted" : "Denied") + "\n"
                        + "Exact wake alarms: " + (exactAlarm ? "Allowed" : "Restricted") + "\n"
                        + "Battery optimization: " + (batteryUnrestricted ? "Unrestricted" : "Optimized")
        );
    }

    private void openHomeScreen() {
        Intent home = new Intent(Intent.ACTION_MAIN);
        home.addCategory(Intent.CATEGORY_HOME);
        home.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(home);
    }

    private void fixMissingPermissions() {
        if (checkSelfPermission("android.permission.READ_CALENDAR") != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] { "android.permission.READ_CALENDAR" }, REQ_CALENDAR);
            return;
        }
        AlarmManager am = getSystemService(AlarmManager.class);
        if (am != null && !am.canScheduleExactAlarms()) {
            Intent intent = new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                    Uri.parse("package:" + getPackageName()));
            startActivity(intent);
            return;
        }
        Intent details = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + getPackageName()));
        startActivity(details);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        runRecovery(false);
    }
}
