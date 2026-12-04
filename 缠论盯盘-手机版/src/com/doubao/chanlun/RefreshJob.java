package com.doubao.chanlun;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;

public class RefreshJob extends android.app.job.JobService {

    static final int JID = 7001;

    public static void runNow(Context c) {
        schedule(c, 0);
    }

    public static void schedule(Context c, long delayMs) {
        JobScheduler js = (JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (js == null) return;
        JobInfo.Builder b = new JobInfo.Builder(JID, new ComponentName(c, RefreshJob.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setOverrideDeadline(Math.max(1000, delayMs))
                .setPersisted(false);
        try { js.schedule(b.build()); } catch (Exception ignore) { }
    }

    @Override
    public boolean onStartJob(android.app.job.JobParameters p) {
        new Thread(new Runnable() {
            @Override public void run() {
                try { PickLocal.maybeRun(RefreshJob.this); } catch (Throwable ignore) { }
                try {
                    Store.setCache(RefreshJob.this, Data.refresh(RefreshJob.this));
                } catch (Exception ignore) { }
                WidgetProvider.updateAll(RefreshJob.this);
                jobFinished(p, false);
            }
        }).start();
        return true;
    }

    @Override
    public boolean onStopJob(android.app.job.JobParameters p) { return false; }
}
