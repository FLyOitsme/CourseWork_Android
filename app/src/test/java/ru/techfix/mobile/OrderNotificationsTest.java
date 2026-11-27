package ru.techfix.mobile;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.Intent;
import androidx.navigation.NavController;
import androidx.navigation.fragment.NavHostFragment;
import androidx.test.core.app.ApplicationProvider;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import ru.techfix.mobile.data.Models.OrderEvent;
import ru.techfix.mobile.notifications.OrderNotifications;

/** Проверяет подписку, системные уведомления и переход из шторки к заказу. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class OrderNotificationsTest {
    private TechFixApplication app;
    private OrderNotifications alerts;
    private NotificationManager manager;
    private CompletableFuture<List<OrderEvent>> response;
    private int requests;

    /** Подставляет управляемую ленту, сохраняя реальные канал, расписание и навигацию. */
    @Before public void setUp() {
        app = ApplicationProvider.getApplicationContext();
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS);
        alerts = app.notifications();
        manager = app.getSystemService(NotificationManager.class);
        response = CompletableFuture.completedFuture(List.of());
        app.replaceRepository(new FakeRepository() {
            /** Возвращает заранее подготовленный ответ тестового сервера. */
            @Override public CompletableFuture<List<OrderEvent>> getOrderEvents() {
                requests++;
                return response;
            }
        });
    }

    /** Проверяет полный путь от включения до открытия конкретной заявки по нажатию. */
    @Test public void postsNewEventAndOpensOrderDetails() {
        assertFalse(alerts.isEnabled());
        alerts.setEnabled(true);
        JobScheduler scheduler = app.getSystemService(JobScheduler.class);
        JobInfo job = scheduler.getAllPendingJobs().get(0);
        assertTrue(job.isPeriodic());
        assertTrue(job.isPersisted());
        assertEquals(JobInfo.NETWORK_TYPE_ANY, job.getNetworkType());
        OrderEvent done = new OrderEvent("event-2", "REP-2831", "DONE", "", System.currentTimeMillis());
        OrderEvent old = new OrderEvent("event-1", "REP-2847", "CONFIRMED", "", 1);
        response = CompletableFuture.completedFuture(List.of(done, old));
        alerts.refresh().join();
        assertEquals(1, manager.getActiveNotifications().length);
        assertEquals(done.id(), manager.getActiveNotifications()[0].getTag());
        Notification notification = manager.getActiveNotifications()[0].getNotification();
        assertEquals("Ремонт завершён", notification.extras.getCharSequence(Notification.EXTRA_TEXT));
        assertEquals(OrderNotifications.CHANNEL, notification.getChannelId());
        Intent intent = shadowOf(notification.contentIntent).getSavedIntent();
        try (var activity = Robolectric.buildActivity(MainActivity.class, intent).setup()) {
            NavHostFragment host = (NavHostFragment) activity.get().getSupportFragmentManager()
                    .findFragmentById(R.id.nav_host);
            NavController nav = host.getNavController();
            assertEquals(R.id.orderDetailsFragment, nav.getCurrentDestination().getId());
            assertEquals(done.orderId(), nav.getCurrentBackStackEntry().getArguments().getString("orderId"));
        }
        manager.cancel(done.id(), 1);
        new OrderNotifications(app, app.getContainer()).refresh().join();
        assertEquals(0, manager.getActiveNotifications().length);
        alerts.setEnabled(false);
        assertTrue(scheduler.getAllPendingJobs().isEmpty());
    }

    /** Запоздалый ответ предыдущей подписки не публикует события после выключения. */
    @Test public void disablingDuringRequestDiscardsResult() {
        response = new CompletableFuture<>();
        alerts.setEnabled(true);
        CompletableFuture<Void> first = alerts.refresh();
        assertSame(first, alerts.refresh());
        assertEquals(1, requests);
        alerts.setEnabled(false);
        response.complete(List.of(new OrderEvent("old", "id", "DONE", "", System.currentTimeMillis())));
        first.join();
        assertEquals(0, manager.getActiveNotifications().length);
    }

    /** Отказ в разрешении блокирует запросы, ошибка сети допускает следующую успешную попытку. */
    @Test public void permissionAndNetworkFailuresRecover() {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS);
        alerts.setEnabled(true);
        assertFalse(alerts.canPost());
        assertEquals(0, requests);
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS);
        response = CompletableFuture.failedFuture(new IllegalStateException("offline"));
        assertTrue(alerts.refresh().isCompletedExceptionally());
        response = CompletableFuture.completedFuture(List.of(
                new OrderEvent("recovered", "id", "IN_PROGRESS", "", System.currentTimeMillis())));
        alerts.refresh().join();
        assertEquals(1, manager.getActiveNotifications().length);
        alerts.setEnabled(false);
        assertEquals(0, manager.getActiveNotifications().length);
    }
}
