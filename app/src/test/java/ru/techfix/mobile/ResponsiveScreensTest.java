package ru.techfix.mobile;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.fragment.app.Fragment;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import ru.techfix.mobile.data.Models.RepairRequest;
import ru.techfix.mobile.data.Models.RequestStatus;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.shadows.ShadowDialog;

import ru.techfix.mobile.data.FakeTechFixRepository;
import ru.techfix.mobile.ui.booking.BookingFragment;
import ru.techfix.mobile.ui.booking.BookingSuccessFragment;
import ru.techfix.mobile.ui.home.HomeFragment;
import ru.techfix.mobile.ui.profile.ProfileFragment;
import ru.techfix.mobile.ui.requests.OrderDetailsFragment;
import ru.techfix.mobile.ui.requests.OrderViews;
import ru.techfix.mobile.ui.requests.RequestsFragment;
import ru.techfix.mobile.ui.services.ServicesFragment;

/** Измеряет нативные компоненты с русским текстом и системным масштабом шрифта. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, qualifiers = "ru-w320dp-h600dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ResponsiveScreensTest {

    /** При 200% статус остаётся читаемым, а на широком экране номер возвращается в ту же строку. */
    @Test public void confirmedOrderFitsNarrowAndWideCard() {
        RuntimeEnvironment.setFontScale(2f);
        try (ActivityController<TestHostActivity> host = TestHostActivity.launch()) {
            View card = host.get().getLayoutInflater().inflate(R.layout.view_active_order, null);
            TextView status = card.findViewById(R.id.status);
            TextView number = card.findViewById(R.id.orderId);
            status.setText("●  Подтверждено");
            String uuid = "78e4fc25-d8ab-4341-b09d-db4812d6fca4";
            number.setText(OrderViews.displayNumber(uuid));
            assertEquals("№ 78e4fc25…", number.getText().toString());
            assertEquals("REP-2847", OrderViews.displayNumber("REP-2847"));
            measure(card, 288, View.MeasureSpec.UNSPECIFIED, 0);
            assertTrue(number.getTop() >= status.getBottom());
            assertEquals(1, status.getLineCount());
            measure(card, 700, View.MeasureSpec.UNSPECIFIED, 0);
            assertTrue(number.getLeft() >= status.getRight());
        }
    }

    /** На узком экране все разделы со шрифтом 200% помещаются по ширине и прокручиваются. */
    @Test public void screensFitWithDoubleFontAndLimitedHeight() {
        RuntimeEnvironment.setFontScale(2f);
        try (ActivityController<TestHostActivity> host = TestHostActivity.launch()) {
            ((TechFixApplication) host.get().getApplication()).replaceRepository(new FakeTechFixRepository());
            Fragment[] screens = { new HomeFragment(), new RequestsFragment(), new OrderDetailsFragment(),
                    new ServicesFragment(), new BookingFragment(), new BookingSuccessFragment(), new ProfileFragment() };
            for (Fragment screen : screens) {
                TestHostActivity.show(host.get(), screen, new Bundle());
                ScrollView scroll = (ScrollView) screen.requireView();
                measure(scroll, 320, View.MeasureSpec.EXACTLY, 180);
                checkWidths(scroll);
                View content = scroll.getChildAt(0);
                assertTrue(screen.getClass().getSimpleName(), content.getHeight() >= scroll.getHeight());
                if (content.getHeight() > scroll.getHeight()) {
                    scroll.scrollTo(0, content.getHeight());
                    assertTrue(screen.getClass().getSimpleName(), scroll.getScrollY() > 0);
                }
            }
        }
    }

    /** Проверяет сортировку визитов, перевод времени, фильтрацию и раскрытие недели при 200%. */
    @Test public void profileShowsUpcomingVisitsAndFullWeek() {
        RuntimeEnvironment.setFontScale(2f);
        try (ActivityController<TestHostActivity> host = TestHostActivity.launch()) {
            var activity = host.get();
            OffsetDateTime date = OffsetDateTime.now(ZoneOffset.UTC).plusDays(1)
                    .withHour(10).withMinute(0);
            var requests = List.of(visit("Поздний", date.plusDays(1), RequestStatus.CONFIRMED),
                    visit("Отменён", date, RequestStatus.CANCELLED),
                    visit("Прошедший", date.minusDays(2), RequestStatus.CONFIRMED),
                    visit("Ближайший", date, RequestStatus.CONFIRMED));
            ((TechFixApplication) activity.getApplication()).replaceRepository(new FakeRepository() {
                /** Возвращает записи без задержки для проверки готового профиля. */
                @Override public CompletableFuture<List<RepairRequest>> getRequests() {
                    return CompletableFuture.completedFuture(requests);
                }
            });
            View profile = TestHostActivity.show(activity, new ProfileFragment()).requireView();
            ViewGroup visits = profile.findViewById(R.id.appointments);
            assertEquals(2, visits.getChildCount());
            TextView first = visits.getChildAt(0).findViewById(R.id.service);
            assertEquals("Ближайший", first.getText());
            TextView time = visits.getChildAt(0).findViewById(R.id.time);
            assertTrue(time.getText().toString().contains("13:00 МСК"));

            View firstDay = profile.findViewById(R.id.day);
            ViewGroup week = (ViewGroup) firstDay.getParent().getParent();
            ViewGroup item = (ViewGroup) week.getParent();
            assertEquals(View.GONE, week.getVisibility());
            item.findViewById(R.id.row).performClick();
            assertEquals(View.VISIBLE, week.getVisibility());
            assertEquals(8, week.getChildCount()); // Подпись часового пояса и семь дней.
            int marked = 0;
            for (int i = 1; i < week.getChildCount(); i++) {
                TextView day = week.getChildAt(i).findViewById(R.id.day);
                if (day.getText().toString().contains("сегодня")) marked++;
            }
            assertEquals(1, marked);
            measure(profile, 320, View.MeasureSpec.EXACTLY, 600);
            checkWidths(profile);
            item.findViewById(R.id.row).performClick();
            assertEquals(View.GONE, week.getVisibility());
        }
    }

    /** Создаёт визит с известным временем, филиалом и состоянием заявки. */
    private static RepairRequest visit(String name, OffsetDateTime at, RequestStatus status) {
        return new RepairRequest(name, name, "MacBook", status, null, null, at, "Филиал на Советской");
    }

    /** Диалог отмечает сохранённый режим и передаёт выбранное значение в AppCompat. */
    @Test public void profileSavesThemeChoice() {
        try (ActivityController<TestHostActivity> host = TestHostActivity.launch()) {
            TestHostActivity activity = host.get();
            ((TechFixApplication) activity.getApplication()).replaceRepository(new FakeTechFixRepository());
            ProfileFragment profile = TestHostActivity.show(activity, new ProfileFragment());
            ViewGroup content = profile.requireView().findViewById(R.id.container);
            ArrayList<View> matches = new ArrayList<>();
            content.findViewsWithText(matches, activity.getString(R.string.profile_theme), View.FIND_VIEWS_WITH_TEXT);
            assertEquals(1, matches.size());
            View row = (View) matches.get(0).getParent().getParent();
            row.performClick();
            AlertDialog dialog = (AlertDialog) ShadowDialog.getLatestDialog();
            assertEquals(AppTheme.SYSTEM.ordinal(), dialog.getListView().getCheckedItemPosition());
            dialog.getListView().performItemClick(null, AppTheme.DARK.ordinal(), AppTheme.DARK.ordinal());
            assertEquals(AppTheme.DARK, AppTheme.current(activity));
            assertEquals(AppCompatDelegate.MODE_NIGHT_YES, AppCompatDelegate.getDefaultNightMode());
            AppTheme.LIGHT.select(activity);
            assertEquals(AppCompatDelegate.MODE_NIGHT_NO, AppCompatDelegate.getDefaultNightMode());
            AppTheme.SYSTEM.select(activity);
            assertEquals(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM, AppCompatDelegate.getDefaultNightMode());
        }
    }

    /** Задаёт точную ширину и запрашиваемое ограничение высоты в пикселях mdpi. */
    private static void measure(View view, int width, int heightMode, int height) {
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, heightMode));
        view.layout(0, 0, view.getMeasuredWidth(), view.getMeasuredHeight());
    }

    /** Проверяет горизонтальные границы видимых элементов, включая вложенные строки. */
    private static void checkWidths(View parent) {
        if (!(parent instanceof ViewGroup group)) return;
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child.getVisibility() != View.VISIBLE) continue;
            assertTrue(child.toString(), child.getLeft() >= 0 && child.getRight() <= group.getWidth());
            checkWidths(child);
        }
    }
}
