package com.wakebox.app;

import android.app.job.JobParameters;
import android.app.job.JobService;

/** Twice a day, with internet: is there a newer version? */
public class UpdateJob extends JobService {
    static final int ID = 7301;

    @Override
    public boolean onStartJob(final JobParameters params) {
        new Thread(new Runnable() {
            public void run() {
                Updater.background(getApplicationContext());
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
