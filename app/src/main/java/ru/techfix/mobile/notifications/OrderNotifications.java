package ru.techfix.mobile.notifications;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import androidx.core.app.NotificationCompat;
import androidx.navigation.NavDeepLinkBuilder;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import ru.techfix.mobile.MainActivity;
import ru.techfix.mobile.R;
import ru.techfix.mobile.data.Models.OrderEvent;
import ru.techfix.mobile.di.AppContainer;

/** Получает события текущего клиента и публикует их в системном канале ремонтов. */
public final class OrderNotifications {
    public static final String CHANNEL = "repair_updates";
    private static final int JOB_ID = 8085;
    private static final String STARTED = "enabled_since";
    private static final String SEEN = "posted_event_ids";

    private final Context context;
    private final AppContainer container;
    private final NotificationManager manager;
    private final JobScheduler jobs;
    private final SharedPreferences preferences;
    private CompletableFuture<Void> pending;
    private int generation;

    /** Подключает системные службы и восстанавливает настройку подписки. */
    public OrderNotifications(Context context, AppContainer container) {
        this.context = context.getApplicationContext();
        this.container = container;
        manager = context.getSystemService(NotificationManager.class);
        jobs = context.getSystemService(JobScheduler.class);
        preferences = context.getSharedPreferences("order_notifications", Context.MODE_PRIVATE);
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(new NotificationChannel(CHANNEL,
                    context.getString(R.string.notifications_channel), NotificationManager.IMPORTANCE_DEFAULT));
        }
    }

    /** Возвращает выбор пользователя независимо от системного разрешения. */
    public boolean isEnabled() {
        return preferences.contains(STARTED);
    }

    /** Учитывает разрешение Android 13, общий запрет приложения и настройки канала. */
    public boolean canPost() {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) return false;
        if (!manager.areNotificationsEnabled()) return false;
        if (Build.VERSION.SDK_INT < 26) return true;
        NotificationChannel channel = manager.getNotificationChannel(CHANNEL);
        return channel != null && channel.getImportance() != NotificationManager.IMPORTANCE_NONE;
    }

    /** Включает доставку с текущего момента или отменяет проверки и уведомления. */
    public synchronized void setEnabled(boolean enabled) {
        if (enabled == isEnabled()) return;
        generation++;
        pending = null;
        if (enabled) {
            preferences.edit().putLong(STARTED, System.currentTimeMillis()).apply();
            restoreSchedule();
            refresh();
        } else {
            preferences.edit().clear().apply();
            jobs.cancel(JOB_ID);
            manager.cancelAll();
        }
    }

    /** Регистрирует одну сетевую задачу с сохранением расписания после перезагрузки. */
    public void restoreSchedule() {
        if (isEnabled() && jobs.getPendingJob(JOB_ID) == null) {
            JobInfo job = new JobInfo.Builder(JOB_ID, new ComponentName(context, OrderNotificationJob.class))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPeriodic(TimeUnit.MINUTES.toMillis(15))
                    .setPersisted(true)
                    .build();
            if (jobs.schedule(job) != JobScheduler.RESULT_SUCCESS) {
                Log.w("TechFix", "Android не принял фоновую проверку заказов");
            }
        }
    }

    /** Объединяет одновременные запросы от экрана и системного планировщика. */
    public synchronized CompletableFuture<Void> refresh() {
        if (!isEnabled() || !canPost()) return CompletableFuture.completedFuture(null);
        if (pending == null || pending.isDone()) {
            int subscription = generation;
            pending = container.getRepository().getOrderEvents().thenAccept(events -> deliver(events, subscription));
            pending.whenComplete((ignored, error) -> {
                if (error != null) Log.w("TechFix", "Не удалось обновить уведомления", error);
            });
        }
        return pending;
    }

    /** Обрабатывает ленту от старых событий к новым, пропуская уже показанные на устройстве. */
    private synchronized void deliver(List<OrderEvent> events, int subscription) {
        if (subscription != generation || !isEnabled() || !canPost()) return;
        long since = preferences.getLong(STARTED, 0);
        Set<String> seen = new HashSet<>(preferences.getStringSet(SEEN, java.util.Collections.emptySet()));
        int previousSize = seen.size();
        for (int i = events.size() - 1; i >= 0; i--) {
            OrderEvent event = events.get(i);
            if (event.createdAt() < since || seen.contains(event.id())) continue;
            post(event);
            seen.add(event.id());
        }
        if (seen.size() != previousSize) preferences.edit().putStringSet(SEEN, seen).apply();
    }

    /** Создаёт уведомление с переходом в детали по полному идентификатору заявки. */
    @SuppressLint("MissingPermission") // deliver проверяет разрешение перед публикацией.
    private void post(OrderEvent event) {
        Bundle args = new Bundle();
        args.putString("orderId", event.orderId());
        String body = switch (event.type()) {
            case "CONFIRMED" -> context.getString(R.string.notification_confirmed);
            case "IN_PROGRESS" -> context.getString(R.string.notification_in_progress);
            case "DONE" -> context.getString(R.string.notification_done);
            case "CANCELLED" -> context.getString(R.string.notification_cancelled);
            default -> event.message();
        };
        String number = ru.techfix.mobile.ui.requests.OrderViews.displayNumber(event.orderId());
        NotificationCompat.Builder builder = new NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_bell)
                .setContentTitle(context.getString(R.string.notification_title, number))
                .setContentText(body)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(body))
                .setWhen(event.createdAt())
                .setShowWhen(true)
                .setOnlyAlertOnce(true)
                .setAutoCancel(true)
                .setContentIntent(new NavDeepLinkBuilder(context).setComponentName(MainActivity.class)
                        .setGraph(R.navigation.nav_graph).setDestination(R.id.orderDetailsFragment, args)
                        .createPendingIntent());
        manager.notify(event.id(), 1, builder.build());
    }
}
