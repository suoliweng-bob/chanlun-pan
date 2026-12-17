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
                // 11.18.6：系统把后台窗口给我们时顺手对一次表（refresh 内部有 6h TTL 与 20:40/23:30 锚点，
                // 同一天不会重复下载）。以前这个 Job 只算本机票，产线表要等用户主动开 App 才拉。
                try { WrSync.refresh(RefreshJob.this, false, null); } catch (Throwable ignore) { }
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
