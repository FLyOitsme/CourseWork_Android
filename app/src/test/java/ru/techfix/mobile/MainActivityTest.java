package ru.techfix.mobile;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.robolectric.Shadows.shadowOf;

import android.os.Looper;
import android.os.Bundle;
import android.view.View;
import androidx.navigation.NavController;
import androidx.navigation.fragment.NavHostFragment;
import androidx.test.core.app.ActivityScenario;
import com.google.android.material.bottomnavigation.BottomNavigationView;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

/** Тесты навигационной оболочки: стартовый экран и видимость нижнего меню. */
@RunWith(RobolectricTestRunner.class)
public class MainActivityTest {

    /**
     * Проверяет запуск на главном экране с видимой нижней навигацией.
     */
    @Test public void startsOnHomeWithVisibleBottomNav() {
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> {
                BottomNavigationView nav = activity.findViewById(R.id.bottom_nav);
                assertNotNull(nav);
                assertEquals(View.VISIBLE, nav.getVisibility());

                NavController controller = ((NavHostFragment) activity.getSupportFragmentManager()
                        .findFragmentById(R.id.nav_host)).getNavController();
                assertEquals(R.id.homeFragment, controller.getCurrentDestination().getId());
            });
        }
    }

    /**
     * Проверяет видимость нижней панели на экране записи.
     */
    @Test public void bottomNav_visibleOnBookingScreen() {
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            slideMainLooper();
            scenario.onActivity(activity -> {
                NavHostFragment host = (NavHostFragment) activity.getSupportFragmentManager()
                        .findFragmentById(R.id.nav_host);
                assertNotNull(host);
                NavController controller = host.getNavController();
                controller.navigate(R.id.bookingFragment);
                slideMainLooper();

                assertEquals(R.id.bookingFragment, controller.getCurrentDestination().getId());
                assertEquals(View.VISIBLE, activity.findViewById(R.id.bottom_nav).getVisibility());
            });
        }
    }

    /**
     * Проверяет панель на экране успеха и возврат на главный экран.
     */
    @Test public void bottomNav_visibleOnSuccessScreenAndBackOnHome() {
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            slideMainLooper();
            scenario.onActivity(activity -> {
                NavHostFragment host = (NavHostFragment) activity.getSupportFragmentManager()
                        .findFragmentById(R.id.nav_host);
                NavController controller = host.getNavController();
                controller.navigate(R.id.bookingFragment);
                controller.navigate(R.id.bookingSuccessFragment);
                slideMainLooper();
                assertEquals(View.VISIBLE, activity.findViewById(R.id.bottom_nav).getVisibility());

                controller.navigate(R.id.homeFragment);
                slideMainLooper();
                assertEquals(View.VISIBLE, activity.findViewById(R.id.bottom_nav).getVisibility());
            });
        }
    }

    /**
     * Проверяет панель на каждом основном разделе приложения.
     */
    @Test public void bottomNav_visibleOnEveryTopLevelDestination() {
        int[] topLevel = {R.id.homeFragment, R.id.requestsFragment, R.id.bookingFragment,
                R.id.servicesFragment, R.id.profileFragment};
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            for (int destination : topLevel) {
                scenario.onActivity(activity -> {
                    NavHostFragment host = (NavHostFragment) activity.getSupportFragmentManager()
                            .findFragmentById(R.id.nav_host);
                    host.getNavController().navigate(destination);
                    slideMainLooper();
                    assertEquals("Раздел " + destination, View.VISIBLE,
                            activity.findViewById(R.id.bottom_nav).getVisibility());
                });
            }
        }
    }

    /**
     * Проверяет переход нижней панелью к заказам со страницы подробностей.
     */
    @Test public void bottomNav_opensOrdersFromOrderDetails() {
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> {
                NavHostFragment host = (NavHostFragment) activity.getSupportFragmentManager()
                        .findFragmentById(R.id.nav_host);
                NavController controller = host.getNavController();
                Bundle args = new Bundle();
                args.putString("orderId", "REP-2831");
                controller.navigate(R.id.orderDetailsFragment, args);
                slideMainLooper();
                BottomNavigationView nav = activity.findViewById(R.id.bottom_nav);
                nav.setSelectedItemId(R.id.requestsFragment);
                slideMainLooper();
                assertEquals(R.id.requestsFragment, controller.getCurrentDestination().getId());
            });
        }
    }

    /**
     * Выполняет задачи главного Looper для завершения переходов навигации в тесте.
     */
    private static void slideMainLooper() {
        shadowOf(Looper.getMainLooper()).idle();
    }
}
