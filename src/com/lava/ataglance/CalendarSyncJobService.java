package com.lava.ataglance;

import android.app.job.JobParameters;
import android.app.job.JobService;

public class CalendarSyncJobService extends JobService {
    @Override
    public boolean onStartJob(JobParameters params) {
        AtAGlanceWidgetProvider.updateAllWidgets(this);
        if (params != null && params.getJobId() == AtAGlanceWidgetProvider.JOB_ID_CALENDAR_URI) {
            AtAGlanceWidgetProvider.scheduleCalendarObserverJob(this);
        }
        jobFinished(params, false);
        return false;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return false;
    }
}