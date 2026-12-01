package ru.techfix.mobile;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.os.Bundle;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.Spinner;
import android.widget.TextView;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.SavedStateViewModelFactory;
import androidx.lifecycle.ViewModelProvider;
import androidx.test.core.app.ApplicationProvider;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.shadows.ShadowDialog;
import java.util.ArrayList;
import ru.techfix.mobile.data.FakeData;
import ru.techfix.mobile.data.FakeTechFixRepository;
import ru.techfix.mobile.data.Models;
import ru.techfix.mobile.ui.booking.BookingFragment;
import ru.techfix.mobile.ui.booking.BookingSuccessFragment;
import ru.techfix.mobile.ui.home.HomeFragment;
import ru.techfix.mobile.ui.profile.ProfileFragment;
import ru.techfix.mobile.ui.requests.RequestsFragment;
import ru.techfix.mobile.ui.services.ServicesFragment;
import ru.techfix.mobile.vm.BookingState;
import ru.techfix.mobile.vm.BookingViewModel;

/**
 * Robolectric-тесты экранов: проверяют, что фрагменты отрисовывают данные из
 * ресурсов и передают пользовательские события в ViewModel.
 *
 * <p>Вместо {@code FragmentScenario} используется {@link TestHostActivity}:
 * артефакт {@code androidx.fragment:fragment-testing-manifest} не содержит
 * скомпилированного класса {@code R}, и {@code FragmentScenario} падает в
 * Robolectric с {@link NoClassDefFoundError}.
 *
 * <p>Главный поток прокручивается вручную через {@link Looper}, поскольку
 * Robolectric не выполняет автоматически задачи, поставленные в очередь из
 * фоновых потоков (например, {@code postValue} из ViewModel).
 */
@RunWith(RobolectricTestRunner.class)
public class ScreensTest {

    /** Индекс первого динамического View в контейнере {@code fragment_scroll}. */
    private static final int STATIC_CHILDREN = 2;

    /** Индекс первой карточки каталога после заголовка и подсказки. */
    private static final int FIRST_SERVICE_CARD = STATIC_CHILDREN + 1;

    private Application application;
    private ActivityController<TestHostActivity> controller;

    /**
     * Создаёт хост-активити и получает приложение перед проверкой экрана.
     */
    @Before public void setUp() {
        application = ApplicationProvider.getApplicationContext();
        controller = TestHostActivity.launch();
        ((TechFixApplication) application).replaceRepository(new FakeTechFixRepository());
    }

    /**
     * Закрывает хост-активити и восстанавливает демонстрационный репозиторий после проверки.
     */
    @After public void tearDown() {
        if (controller != null) controller.close();
        // Возвращаем рабочий демо-репозиторий: контейнер живёт на уровне процесса
        // и используется следующими тестами, поэтому его НЕЛЬЗЯ закрывать.
        ((TechFixApplication) application).replaceRepository(new FakeTechFixRepository());
    }

    /**
     * Синхронно показывает фрагмент с указанными аргументами в тестовой активити.
     * @param fragment проверяемый фрагмент
     * @param args аргументы навигации или {@code null}
     * @param <F> тип фрагмента
     * @return отображённый экземпляр фрагмента
     */
    private <F extends Fragment> F show(F fragment, Bundle args) {
        return TestHostActivity.show(controller.get(), fragment, args);
    }

    /**
     * Получает представление запущенного фрагмента и проверяет его наличие.
     * @param fragment фрагмент после показа
     * @return корневое представление фрагмента
     */
    private static View viewOf(Fragment fragment) {
        View view = fragment.getView();
        assertNotNull("Фрагмент не создал View", view);
        return view;
    }

    /**
     * Ищет обязательный элемент разметки по идентификатору.
     * @param root корневое представление
     * @param id идентификатор ресурса
     * @param <T> тип ожидаемого элемента
     * @return найденный элемент
     */
    private static <T extends View> T find(View root, int id) {
        T found = root.findViewById(id);
        assertNotNull("Не найден view id=" + id, found);
        return found;
    }

    /**
     * Собирает тексты всех вложенных текстовых элементов для проверки экрана.
     * @param view корневое представление
     * @return тексты элементов, разделённые переводами строк
     */
    private static String textsOf(View view) {
        StringBuilder builder = new StringBuilder();
        collectText(view, builder);
        return builder.toString();
    }

    /**
     * Рекурсивно добавляет содержимое текстовых элементов в накопитель.
     * @param view текущий элемент дерева
     * @param builder накопитель текста
     */
    private static void collectText(View view, StringBuilder builder) {
        if (view instanceof TextView textView) {
            CharSequence text = textView.getText();
            if (text != null) builder.append(text).append('\n');
        }
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                collectText(group.getChildAt(i), builder);
            }
        }
    }

    /**
     * Получает ViewModel из того же хранилища, которое использует проверяемый фрагмент.
     * @param fragment экран записи
     * @return связанная с экраном ViewModel
     */
    private static BookingViewModel viewModelOf(BookingFragment fragment) {
        return new ViewModelProvider(fragment, new SavedStateViewModelFactory(
                fragment.requireActivity().getApplication(), fragment, fragment.getArguments()))
                .get(BookingViewModel.class);
    }

    /**
     * Читает опубликованное состояние мастера записи у проверяемого экрана.
     * @param fragment экран записи
     * @return текущее состояние формы
     */
    private static BookingState stateOf(BookingFragment fragment) {
        return viewModelOf(fragment).getState().getValue();
    }

    /**
     * Выполняет ожидающие задачи главного Looper в Robolectric.
     */
    private static void idle() {
        shadowOf(Looper.getMainLooper()).idle();
    }

    /** Действие над запущенным фрагментом записи. */
    private interface BookingAssertion {

        /**
         * Выполняет проверку над показанным экраном записи.
         * @param fragment запущенный фрагмент записи
         */
        void run(BookingFragment fragment);
    }

    /**
     * Открывает форму записи и запускает переданную проверку.
     * @param args аргументы навигации или {@code null}
     * @param action действие над открытым экраном
     */
    private void withBooking(Bundle args, BookingAssertion action) {
        action.run(show(new BookingFragment(), args));
    }

    // ------------------------------------------------------------- Read-only screens

    /**
     * Проверяет карточку ремонта и переход к записи на главном экране.
     */
    @Test public void homeFragment_rendersLoadedState() {
        HomeFragment fragment = show(new HomeFragment(), null);
        String allText = textsOf(viewOf(fragment));
        assertTrue(allText.contains("Здравствуйте, Сергей"));
        assertTrue(allText.contains("Записаться на ремонт"));
        assertTrue(allText.contains("REP-2847"));
    }

    /**
     * Проверяет статистику, контакты и пункты профиля.
     */
    @Test public void profileFragment_showsUserAndMenu() {
        ProfileFragment fragment = show(new ProfileFragment(), null);
        String allText = textsOf(viewOf(fragment));

        assertTrue(allText, allText.contains("Ремонтов"));
        assertTrue(allText, allText.contains("Мои устройства"));
        assertTrue(allText, allText.contains("640 ₽"));
        assertTrue(allText, allText.contains("ул. Ленина, 45"));
    }

    @Test public void profileFragment_addsDeviceAndUpdatesCount() throws Exception {
        ProfileFragment fragment = show(new ProfileFragment(), null);
        View root = viewOf(fragment);
        TextView count = find(root, R.id.profileDeviceCount);
        waitForText(count, "3");

        ArrayList<View> matches = new ArrayList<>();
        root.findViewsWithText(matches, "Мои устройства", View.FIND_VIEWS_WITH_TEXT);
        assertEquals(1, matches.size());
        ((View) matches.get(0).getParent().getParent()).performClick();
        AlertDialog list = (AlertDialog) ShadowDialog.getLatestDialog();
        assertEquals(3, list.getListView().getAdapter().getCount());
        list.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        idle();

        AlertDialog form = (AlertDialog) ShadowDialog.getLatestDialog();
        form.<EditText>findViewById(R.id.model).setText("Pixel 9");
        form.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        waitForText(count, "4");

        ((View) matches.get(0).getParent().getParent()).performClick();
        AlertDialog updated = (AlertDialog) ShadowDialog.getLatestDialog();
        assertEquals(4, updated.getListView().getAdapter().getCount());
    }

    @Test public void bookingFragment_addsDeviceAndSelectsIt() throws Exception {
        BookingFragment fragment = show(new BookingFragment(), null);
        View root = viewOf(fragment);
        viewModelOf(fragment).selectService("diag");
        find(root, R.id.addDevice).performClick();
        idle();
        AlertDialog form = (AlertDialog) ShadowDialog.getLatestDialog();
        form.<EditText>findViewById(R.id.model).setText("Pixel 9");
        form.getButton(AlertDialog.BUTTON_POSITIVE).performClick();

        Spinner spinner = find(root, R.id.deviceSpinner);
        for (int i = 0; i < 60 && spinner.getAdapter().getCount() != 4; i++) {
            Thread.sleep(50);
            idle();
        }
        assertEquals(4, spinner.getAdapter().getCount());
        assertEquals("Pixel 9", spinner.getSelectedItem().toString());
        assertEquals("diag", stateOf(fragment).serviceId);
        assertEquals(viewModelOf(fragment).devices().get(3).id, stateOf(fragment).deviceId);
    }

    private static void waitForText(TextView view, String expected) throws InterruptedException {
        for (int i = 0; i < 60 && !expected.contentEquals(view.getText()); i++) {
            Thread.sleep(50);
            idle();
        }
        assertEquals(expected, view.getText().toString());
    }

    /**
     * Проверяет присутствие всех демонстрационных заказов в списке.
     */
    @Test public void requestsFragment_listsAllRequests() {
        RequestsFragment fragment = show(new RequestsFragment(), null);
        String allText = textsOf(viewOf(fragment));

        for (ru.techfix.mobile.data.RepairOrder order : ru.techfix.mobile.data.OrderCatalog.ORDERS) {
            assertTrue("Нет заказа " + order.id, allText.contains(order.id));
            assertTrue(allText, allText.contains(order.device));
        }
    }

    /**
     * Проверяет услугу, цену и кнопку записи в каталоге.
     */
    @Test public void servicesFragment_showsEveryServiceWithPriceAndButton() {
        ServicesFragment fragment = show(new ServicesFragment(), null);
        String allText = textsOf(viewOf(fragment));

        assertTrue(allText, allText.contains("Замена дисплея"));
        assertTrue(allText, allText.contains("от 2 500 ₽"));
        assertTrue(allText, allText.contains("Записаться на диагностику"));
    }

    // ----------------------------------------------------------------- Booking

    /**
     * Проверяет начальный шаг, видимость блоков и недоступность продолжения.
     */
    @Test public void bookingFragment_startsOnDeviceStep() {
        withBooking(null, fragment -> {
            View root = viewOf(fragment);
            assertEquals(View.VISIBLE, find(root, R.id.stepDevice).getVisibility());
            assertEquals(View.GONE, find(root, R.id.stepPlace).getVisibility());
            assertEquals(View.GONE, find(root, R.id.stepTime).getVisibility());

            MaterialButton next = find(root, R.id.next);
            assertEquals(application.getString(R.string.booking_next), next.getText().toString());
            assertFalse("Пока не выбрана услуга, дальше нельзя", next.isEnabled());
            assertEquals(application.getString(R.string.booking_step, 1),
                    ((TextView) find(root, R.id.stepLabel)).getText().toString());
        });
    }

    /**
     * Проверяет выбор устройства и услуги из аргументов навигации.
     */
    @Test public void bookingFragment_prefillsFromArguments() {
        Bundle args = new Bundle();
        args.putString("deviceId", "iphone");
        args.putString("serviceId", "screen");

        withBooking(args, fragment -> {
            View root = viewOf(fragment);
            assertEquals("iPhone 14 Pro · F2LQ9876",
                    ((Spinner) find(root, R.id.deviceSpinner)).getSelectedItem().toString());
            assertTrue(((Spinner) find(root, R.id.serviceSpinner))
                    .getSelectedItem().toString().startsWith("Ремонт экрана"));

            assertEquals("iphone", stateOf(fragment).deviceId);
            assertEquals("screen", stateOf(fragment).serviceId);
        });
    }

    /**
     * Проверяет активацию кнопки и переход к выбору филиала.
     */
    @Test public void bookingFragment_nextEnablesAfterSelectionAndMovesToPlace() {
        withBooking(null, fragment -> {
            MaterialButton next = find(viewOf(fragment), R.id.next);
            viewModelOf(fragment).selectService("diag");
            idle();
            assertTrue("Устройство подставляется спиннером автоматически", next.isEnabled());

            next.performClick();
            idle();

            assertEquals(BookingState.Step.PLACE, stateOf(fragment).step);
            assertEquals(View.VISIBLE, find(viewOf(fragment), R.id.stepPlace).getVisibility());
            assertEquals(application.getString(R.string.booking_pick_time), next.getText().toString());
        });
    }

    /**
     * Проверяет итог записи, прогресс и активацию подтверждения после выбора времени.
     */
    @Test public void bookingFragment_timeStepShowsSummaryAndConfirmButton() {
        withBooking(null, fragment -> {
            BookingViewModel viewModel = viewModelOf(fragment);
            viewModel.selectDevice("mac");
            viewModel.selectService("battery");
            viewModel.setBranch("Выездной мастер");
            viewModel.setDate("Сегодня, 22 октября");
            viewModel.next();
            viewModel.next();
            idle();

            View root = viewOf(fragment);
            assertEquals(View.VISIBLE, find(root, R.id.stepTime).getVisibility());
            assertEquals(View.GONE, find(root, R.id.stepDevice).getVisibility());

            String summary = ((TextView) find(root, R.id.summary)).getText().toString();
            assertTrue(summary, summary.contains("MacBook Pro 14\""));
            assertTrue(summary, summary.contains("Замена аккумулятора"));
            assertTrue(summary, summary.contains("Выездной мастер"));

            MaterialButton next = find(root, R.id.next);
            assertFalse("Без выбранного времени подтвердить нельзя", next.isEnabled());
            assertEquals(application.getString(R.string.booking_confirm), next.getText().toString());
            assertEquals(100, ((LinearProgressIndicator) find(root, R.id.progress)).getProgress());

            viewModel.setTime("13:00");
            idle();
            assertTrue(next.isEnabled());
            assertTrue(((TextView) find(root, R.id.summary)).getText().toString().contains("13:00"));
        });
    }

    /**
     * Проверяет создание кнопки для каждого доступного времени.
     */
    @Test public void bookingFragment_timeGroupHasOneRadioPerSlot() {
        withBooking(null, fragment -> {
            LinearLayout group = find(viewOf(fragment), R.id.timeGroup);
            assertEquals(FakeData.TIMES.size(), group.getChildCount());
            for (int i = 0; i < group.getChildCount(); i++) {
                assertEquals(FakeData.TIMES.get(i), ((RadioButton) group.getChildAt(i)).getText().toString());
            }
        });
    }

    /**
     * Проверяет передачу выбранного времени из радио-группы в состояние.
     */
    @Test public void bookingFragment_selectingRadioUpdatesState() {
        withBooking(null, fragment -> {
            LinearLayout group = find(viewOf(fragment), R.id.timeGroup);
            ((RadioButton) group.getChildAt(2)).performClick();
            idle();
            assertEquals(FakeData.TIMES.get(2), stateOf(fragment).time);
        });
    }

    /**
     * Проверяет сохранение введённого комментария в состоянии формы.
     */
    @Test public void bookingFragment_noteTypingUpdatesState() {
        withBooking(null, fragment -> {
            EditText note = find(viewOf(fragment), R.id.note);
            note.setText("Не включается после падения");
            idle();
            assertEquals("Не включается после падения", stateOf(fragment).note);
        });
    }

    /**
     * Проверяет название услуги и начальную цену в списке выбора.
     */
    @Test public void bookingFragment_serviceSpinnerLabelContainsPrice() {
        withBooking(null, fragment -> {
            Models.Service first = FakeData.SERVICES.get(0);
            assertEquals(application.getString(R.string.booking_service_option, first.name, first.priceFrom),
                    ((Spinner) find(viewOf(fragment), R.id.serviceSpinner)).getSelectedItem().toString());
        });
    }

    // ----------------------------------------------------------- Booking success

    /**
     * Проверяет показ даты, времени и филиала на экране подтверждения.
     */
    @Test public void bookingSuccessFragment_rendersDetailsFromArguments() {
        Bundle args = new Bundle();
        args.putString("date", "Завтра, 23 октября");
        args.putString("time", "15:30");
        args.putString("branch", "Филиал на Советской");

        BookingSuccessFragment fragment = show(new BookingSuccessFragment(), args);
        View root = viewOf(fragment);

        assertEquals(application.getString(R.string.booking_confirmed_body,
                "Завтра, 23 октября", "15:30"),
                ((TextView) find(root, R.id.body)).getText().toString());

        String details = ((TextView) find(root, R.id.details)).getText().toString();
        assertTrue(details, details.contains("Филиал на Советской"));
        assertTrue(details, details.contains("15:30"));
        assertTrue(details, details.contains("Завтра, 23 октября"));
    }

    /**
     * Проверяет открытие подтверждения без аргументов навигации.
     */
    @Test public void bookingSuccessFragment_withoutArguments_doesNotCrash() {
        BookingSuccessFragment fragment = show(new BookingSuccessFragment(), null);
        assertNotNull(find(viewOf(fragment), R.id.body));
    }
}
