package de.hitzler.sicherwerk;

import android.app.job.JobParameters;
import android.app.job.JobService;

public class BackupJob extends JobService {
    private volatile boolean stopped = false;

    @Override
    public boolean onStartJob(final JobParameters p) {
        stopped = false;
        new Thread(() -> {
            Engine.Result r = new Engine.Result();
            final boolean[] stopNote = {false};
            try {
                if (Store.get(getApplicationContext()).statusIcon()) Notif.watch(getApplicationContext(), stopNote);
                if (!Engine.running.get()) r = Engine.run(getApplicationContext(), false, 8 * 60 * 1000L);
            } catch (Exception ignored) { }
            stopNote[0] = true;
            boolean more = r.more && !stopped;
            jobFinished(p, false);
            Sched.schedule(getApplicationContext());
            if (more) Sched.later(getApplicationContext());
        }, "sw-job").start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters p) {
        stopped = true;
        Engine.cancel = true;
        return false;
    }
}
