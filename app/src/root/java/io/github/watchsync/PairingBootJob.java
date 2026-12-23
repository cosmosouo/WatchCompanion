package io.github.watchsync;

import android.app.job.JobParameters;
import android.app.job.JobService;
import java.util.concurrent.Future;

public final class PairingBootJob extends JobService {
    private Future<?> task;
    private JobParameters active;

    @Override
    public boolean onStartJob(JobParameters params) {
        active = params;
        task = PairingSetup.executeBoot(this, () -> {
            if (active == params) {
                active = null;
                jobFinished(params, false);
            }
        });
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        active = null;
        if (task != null) {
            task.cancel(true);
            task = null;
        }
        return false;
    }
}
