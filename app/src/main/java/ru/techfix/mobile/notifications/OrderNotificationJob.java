package ru.techfix.mobile.notifications;

import android.app.job.JobParameters;
import android.app.job.JobService;
import android.os.Handler;
import android.os.Looper;
import ru.techfix.mobile.TechFixApplication;

/** Проверяет серверную ленту в фоне, когда Android предоставляет сеть и время. */
public final class OrderNotificationJob extends JobService {
    private JobParameters running;
    private final Handler main = new Handler(Looper.getMainLooper());

    /** Завершает фоновую задачу после асинхронного ответа репозитория. */
    @Override public boolean onStartJob(JobParameters params) {
        running = params;
        ((TechFixApplication) getApplication()).notifications().refresh()
                .whenComplete((ignored, error) -> main.post(() -> {
                    if (running == params) {
                        running = null;
                        jobFinished(params, error != null);
                    }
                }));
        return true;
    }

    /** Разрешает Android повторить прерванную проверку при восстановлении условий. */
    @Override public boolean onStopJob(JobParameters params) {
        running = null;
        return true;
    }
}
