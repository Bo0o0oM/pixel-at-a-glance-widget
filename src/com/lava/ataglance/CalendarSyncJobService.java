package com.lava.ataglance;

import android.app.job.JobParameters;
import android.app.job.JobService;
import android.os.Handler;
import android.os.Looper;

public class CalendarSyncJobService extends JobService {
    @Override
    public boolean onStartJob(JobParameters params) {
        final int jobId = (params != null) ? params.getJobId() : -1;
        final boolean restored = AtAGlanceWidgetProvider.ensureSearchProvider(this);
        final long nextBoundaryMs = AtAGlanceWidgetProvider.updateAllWidgetsAndReturnNext(this);
        jobFinished(params, false);
        new Handler(Looper.getMainLooper()).post(() -> {
            if (restored) {
                AtAGlanceWidgetProvider.triggerQsbRebind(getApplicationContext());
            }
            AtAGlanceWidgetProvider.scheduleNextRefresh(getApplicationContext(), nextBoundaryMs, jobId);
            if (jobId == AtAGlanceWidgetProvider.JOB_ID_CALENDAR_A
                    || jobId == AtAGlanceWidgetProvider.JOB_ID_CALENDAR_B) {
                AtAGlanceWidgetProvider.scheduleCalendarObserverJob(getApplicationContext(), jobId);
            }
        });
        return false;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return false;
    }
}
