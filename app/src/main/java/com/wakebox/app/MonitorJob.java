package com.wakebox.app;

import android.annotation.TargetApi;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;

/** Runs {@link Monitor#check} about every 30 minutes, even when the app is closed. Android 5.0+ only. */
@TargetApi(21)
public class MonitorJob extends JobService {
    private static final int ID = 42;

    /** Callers must check Build.VERSION.SDK_INT >= 21 first. */
    public static void schedule(Context c) {
        try {
            JobScheduler js = (JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            for (JobInfo j : js.getAllPendingJobs()) {
                if (j.getId() == ID) return;   // already scheduled
            }
            JobInfo.Builder b = new JobInfo.Builder(ID, new ComponentName(c, MonitorJob.class))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPeriodic(30 * 60 * 1000L)
                    .setPersisted(true);
            js.schedule(b.build());
        } catch (Exception e) {
            // ignore
        }
    }

    public static void cancel(Context c) {
        try {
            ((JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE)).cancel(ID);
        } catch (Exception e) {
            // ignore
        }
    }

    @Override
    public boolean onStartJob(final JobParameters params) {
        new Thread(new Runnable() {
            public void run() {
                try {
                    Monitor.check(getApplicationContext());
                } catch (Exception e) {
                    // never crash the job
                }
                jobFinished(params, false);
            }
        }).start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return false;
    }
}
