package de.hitzler.sicherwerk;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.provider.MediaStore;

/** Plant die automatische Sicherung: bei neuen Fotos und zusätzlich alle paar Stunden. */
final class Sched {
    static final int ID_CONTENT = 1, ID_PERIODIC = 4, ID_LATER = 3, ID_OLD_PERIODIC = 2;

    static void schedule(Context c) {
        JobScheduler js = c.getSystemService(JobScheduler.class);
        if (js == null) return;
        Store st = Store.get(c);
        if (!st.auto() || !st.configured()) { js.cancel(ID_CONTENT); js.cancel(ID_PERIODIC); js.cancel(ID_OLD_PERIODIC); js.cancel(ID_LATER); return; }
        js.cancel(ID_OLD_PERIODIC);
        ComponentName cn = new ComponentName(c, BackupJob.class);

        JobInfo.Builder a = new JobInfo.Builder(ID_CONTENT, cn)
                .addTriggerContentUri(new JobInfo.TriggerContentUri(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS))
                .addTriggerContentUri(new JobInfo.TriggerContentUri(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS))
                .setTriggerContentUpdateDelay(15000)
                .setTriggerContentMaxDelay(120000)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                .setRequiresCharging(st.charge());
        js.schedule(a.build());

        JobInfo.Builder p = new JobInfo.Builder(ID_PERIODIC, cn)
                .setPeriodic(60L * 60 * 1000, 20L * 60 * 1000)
                .setPersisted(true)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                .setRequiresCharging(st.charge());
        // Nicht neu planen, wenn schon vorhanden – sonst würde der Takt jedes Mal von vorn beginnen
        boolean has = false;
        for (JobInfo ji : js.getAllPendingJobs()) if (ji.getId() == ID_PERIODIC) has = true;
        if (!has) js.schedule(p.build());
    }

    /** Rest nach kurzer Pause nachschieben (z. B. wenn die Laufzeit eines Jobs voll war). */
    static void later(Context c) {
        JobScheduler js = c.getSystemService(JobScheduler.class);
        if (js == null) return;
        Store st = Store.get(c);
        js.schedule(new JobInfo.Builder(ID_LATER, new ComponentName(c, BackupJob.class))
                .setMinimumLatency(90000)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                .setRequiresCharging(st.charge())
                .build());
    }

    /** Einstellungen geändert: periodischen Job mit neuen Bedingungen neu anlegen. */
    static void reschedule(Context c) {
        JobScheduler js = c.getSystemService(JobScheduler.class);
        if (js != null) js.cancel(ID_PERIODIC);
        schedule(c);
    }
}
