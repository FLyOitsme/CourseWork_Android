package ru.techfix.mobile;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.os.Looper;
import androidx.lifecycle.SavedStateHandle;
import androidx.test.core.app.ApplicationProvider;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import ru.techfix.mobile.data.FakeTechFixRepository;
import ru.techfix.mobile.data.Models;
import ru.techfix.mobile.vm.BookingState;
import ru.techfix.mobile.vm.BookingViewModel;

/** Тесты логики мастера записи: шаги, предзаполнение, валидация и отправка. */
@RunWith(RobolectricTestRunner.class)
public class BookingViewModelTest {

    private Application application;
    private FakeRepository repository;
    private SavedStateHandle handle;
    private BookingViewModel viewModel;

    /**
     * Устанавливает тестовый репозиторий и создаёт мастер записи с пустым сохранённым состоянием.
     */
    @Before public void setUp() {
        application = ApplicationProvider.getApplicationContext();
        repository = new FakeRepository();
        ((TechFixApplication) application).replaceRepository(repository);
        handle = new SavedStateHandle();
        viewModel = new BookingViewModel(application, handle);
    }

    /**
     * Восстанавливает демонстрационный репозиторий после каждой проверки.
     */
    @After public void tearDown() {
        // Возвращаем рабочий демо-репозиторий: контейнер общий для процесса,
        // закрывать его реализацию нельзя — следующий тест останется без пула.
        ((TechFixApplication) application).replaceRepository(new FakeTechFixRepository());
    }

    /**
     * Заполняет обязательные поля и комментарий корректными значениями, не меняя шаг формы.
     */
    private void fillAllFields() {
        viewModel.selectDevice("mac");
        viewModel.selectService("battery");
        viewModel.setBranch("Сервисный центр на Ленина");
        viewModel.setNote("Не держит заряд");
        viewModel.setDate("Завтра, 23 октября");
        viewModel.setTime("13:00");
    }

    /**
     * Читает текущее опубликованное состояние проверяемой ViewModel.
     * @return снимок состояния мастера записи
     */
    private BookingState state() {
        return viewModel.getState().getValue();
    }

    /**
     * Проверяет запуск мастера на шаге устройства без выбора.
     */
    @Test public void initialState_isFirstStepWithoutSelection() {
        assertEquals(BookingState.Step.DEVICE, state().step);
        assertFalse(state().canGoNextFromDevice());
    }

    /**
     * Проверяет запрет перехода без устройства либо услуги.
     */
    @Test public void next_withoutSelection_staysOnDeviceStep() {
        viewModel.next();
        assertEquals(BookingState.Step.DEVICE, state().step);

        viewModel.selectDevice("mac");
        viewModel.next();
        assertEquals("Нужна ещё услуга", BookingState.Step.DEVICE, state().step);
    }

    /**
     * Проверяет переходы по шагам и отсутствие перехода после последнего.
     */
    @Test public void next_movesThroughAllSteps() {
        viewModel.selectDevice("mac");
        viewModel.selectService("diag");

        viewModel.next();
        assertEquals(BookingState.Step.PLACE, state().step);

        viewModel.setBranch("Филиал на Советской");
        viewModel.next();
        assertEquals(BookingState.Step.TIME, state().step);

        viewModel.next();
        assertEquals("На последнем шаге next ничего не делает", BookingState.Step.TIME, state().step);
    }

    /**
     * Проверяет запрет перехода от филиала без его выбора.
     */
    @Test public void next_fromPlace_requiresBranch() {
        viewModel.selectDevice("mac");
        viewModel.selectService("diag");
        viewModel.next();

        viewModel.setBranch("");
        viewModel.next();
        assertEquals(BookingState.Step.PLACE, state().step);
    }

    /**
     * Проверяет результат возврата на первом шаге формы.
     */
    @Test public void back_returnsFalseOnFirstStep() {
        assertFalse("С первого шага нужно закрывать экран", viewModel.back());
        assertEquals(BookingState.Step.DEVICE, state().step);
    }

    /**
     * Проверяет обратные переходы без потери уже введённых значений.
     */
    @Test public void back_movesToPreviousStepAndKeepsSelection() {
        viewModel.selectDevice("mac");
        viewModel.selectService("diag");
        viewModel.next();
        viewModel.setBranch("Выездной мастер");
        viewModel.next();

        assertTrue(viewModel.back());
        assertEquals(BookingState.Step.PLACE, state().step);
        assertTrue(viewModel.back());
        assertEquals(BookingState.Step.DEVICE, state().step);
        assertEquals("mac", state().deviceId);
        assertEquals("diag", state().serviceId);
        assertEquals("Выездной мастер", state().branch);
    }

    /**
     * Проверяет сохранение всех выбранных значений в состоянии.
     */
    @Test public void selections_areStoredInState() {
        fillAllFields();

        BookingState state = state();
        assertEquals("mac", state.deviceId);
        assertEquals("battery", state.serviceId);
        assertEquals("Сервисный центр на Ленина", state.branch);
        assertEquals("Не держит заряд", state.note);
        assertEquals("Завтра, 23 октября", state.date);
        assertEquals("13:00", state.time);
    }

    /**
     * Проверяет, что предзаполнение не стирает значения при аргументе {@code null}.
     */
    @Test public void prefill_setsOnlyProvidedValues() {
        viewModel.selectService("diag");
        viewModel.prefill("asus", null);

        assertEquals("asus", state().deviceId);
        assertEquals("Существующая услуга сохраняется", "diag", state().serviceId);

        viewModel.prefill(null, "clean");
        assertEquals("asus", state().deviceId);
        assertEquals("clean", state().serviceId);
    }

    /**
     * Проверяет восстановление выбора после создания новой ViewModel.
     */
    @Test public void stateIsRestoredFromSavedStateHandle() {
        viewModel.selectDevice("iphone");
        viewModel.selectService("battery");

        BookingViewModel restored = new BookingViewModel(application, handle);
        assertEquals("iphone", restored.getState().getValue().deviceId);
        assertEquals("battery", restored.getState().getValue().serviceId);
    }

    /**
     * Проверяет получение всех справочников из репозитория.
     */
    @Test public void listsComeFromRepository() {
        assertEquals(3, viewModel.devices().size());
        assertEquals(4, viewModel.services().size());
        assertEquals(3, viewModel.branches().size());
        assertEquals(3, viewModel.dates().size());
        assertEquals(4, viewModel.times().size());
    }

    /**
     * Проверяет, что неполная форма не вызывает создание записи.
     */
    @Test public void confirm_withoutTime_doesNotCallRepository() {
        fillAllFields();
        viewModel.setTime(null);

        AtomicReference<Models.Booking> result = new AtomicReference<>();
        viewModel.confirm(result::set);

        assertEquals(0, repository.createBookingCalls);
        assertNull(result.get());
        assertFalse(state().submitting);
    }

    /**
     * Проверяет отказ от неизвестного идентификатора устройства.
     */
    @Test public void confirm_withUnknownDevice_doesNotCallRepository() {
        fillAllFields();
        viewModel.selectDevice("unknown-device");

        viewModel.confirm(booking -> { });
        assertEquals(0, repository.createBookingCalls);
    }

    /**
     * Проверяет параметры отправленной записи, вызов обработчика и очистку сохранённого состояния.
     */
    @Test public void confirm_sendsResolvedBookingAndClearsSavedState() {
        fillAllFields();

        AtomicReference<Models.Booking> result = new AtomicReference<>();
        viewModel.confirm(result::set);

        assertTrue("Сразу после вызова идёт отправка", state().submitting);
        assertEquals(1, repository.createBookingCalls);
        Models.Booking booking = repository.createdBookings.get(0);
        assertEquals("mac", booking.deviceId);
        assertEquals("MacBook Pro 14\"", booking.deviceModel);
        assertEquals("Замена аккумулятора", booking.serviceName);
        assertEquals("Сервисный центр на Ленина", booking.branch);
        assertEquals("Не держит заряд", booking.note);
        assertEquals("Завтра, 23 октября", booking.date);
        assertEquals("13:00", booking.time);

        shadowOf(Looper.getMainLooper()).idle();

        assertEquals("Колбэк вызывается с созданной записью", booking, result.get());
        assertNull("Сохранённое состояние удаляется после успеха", handle.get(BookingViewModel.KEY));
        assertNull(state().error);
    }

    /**
     * Проверяет сообщение об ошибке и сброс признака отправки после отказа репозитория.
     */
    @Test public void confirm_onFailure_resetsSubmittingAndShowsError() {
        repository.failBooking();
        fillAllFields();

        AtomicReference<Models.Booking> result = new AtomicReference<>();
        viewModel.confirm(result::set);

        shadowOf(Looper.getMainLooper()).idle();

        assertNull("Колбэк не вызывается при ошибке", result.get());
        assertFalse(state().submitting);
        assertEquals(application.getString(R.string.booking_submit_error), state().error);
    }

    /**
     * Проверяет очистку прежней ошибки при повторной попытке.
     */
    @Test public void confirm_afterFailure_clearsErrorWhenRetrying() {
        repository.failBooking();
        fillAllFields();

        viewModel.confirm(booking -> { });
        shadowOf(Looper.getMainLooper()).idle();
        assertNotNull("Первая попытка завершилась ошибкой", state().error);
        assertFalse(state().submitting);

        // Повторная отправка начинается с очистки ошибки и выставления submitting.
        viewModel.confirm(booking -> { });

        assertNull("Ошибка сбрасывается в начале повторной отправки", state().error);
        assertTrue("Повторная отправка идёт", state().submitting);
        assertEquals(2, repository.createBookingCalls);
    }
}
