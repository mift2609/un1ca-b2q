// SPDX-License-Identifier: GPL-3.0-or-later
package io.mesalabs.unica.dashboard;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;

/** Once-a-day OTA and keybox revocation check while a network is available. */
public final class DashboardJob extends JobService {
    static final int ID = 0x554E3101;
    private static final long DAY = 24L * 60 * 60 * 1000;

    @Override public boolean onStartJob(final JobParameters params) {
        new Thread(() -> {
            try {
                Checks.ota(this);
                Checks.keybox(this);
            } finally {
                jobFinished(params, false);
            }
        }, "unica-dashboard-job").start();
        return true;
    }

    @Override public boolean onStopJob(JobParameters params) {
        return true;
    }

    static void schedule(Context context) {
        try {
            JobScheduler scheduler = context.getSystemService(JobScheduler.class);
            if (scheduler == null || scheduler.getPendingJob(ID) != null) return;
            JobInfo.Builder builder = new JobInfo.Builder(ID, new ComponentName(context, DashboardJob.class))
                    .setPeriodic(DAY).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY);
            try {
                scheduler.schedule(builder.setPersisted(true).build());
            } catch (Throwable noBootPermission) {
                scheduler.schedule(builder.setPersisted(false).build());
            }
        } catch (Throwable unavailable) {
        }
    }
}
