package ru.techfix.mobile;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import ru.techfix.mobile.data.FakeData;
import ru.techfix.mobile.data.FakeTechFixRepository;
import ru.techfix.mobile.data.Models;

/** Тесты локальной реализации {@link ru.techfix.mobile.data.TechFixRepository}. */
@RunWith(RobolectricTestRunner.class)
public class FakeTechFixRepositoryTest {

    private FakeTechFixRepository repository;

    /**
     * Создаёт отдельный экземпляр демонстрационного репозитория перед проверкой.
     */
    @Before public void setUp() {
        repository = new FakeTechFixRepository();
    }

    /**
     * Закрывает фоновый пул репозитория после проверки.
     */
    @After public void tearDown() {
        // Освобождаем пул потоков репозитория, чтобы тесты не оставляли живые потоки.
        repository.close();
    }

    /**
     * Проверяет данные демонстрационного профиля.
     */
    @Test public void getUser_returnsDemoProfile() {
        Models.User user = TestSupport.await(repository.getUser());
        assertNotNull(user);
        assertFalse("Имя не должно быть пустым", user.name.isEmpty());
    }

    /**
     * Проверяет, что основным помечено ровно одно устройство.
     */
    @Test public void getDevices_hasExactlyOnePrimaryDevice() {
        List<Models.Device> devices = TestSupport.await(repository.getDevices());
        assertFalse(devices.isEmpty());
        long primaryCount = devices.stream().filter(device -> device.primary).count();
        assertEquals("Должно быть ровно одно основное устройство", 1, primaryCount);
    }

    /**
     * Проверяет уникальность идентификаторов устройств.
     */
    @Test public void getDevices_idsAreUnique() {
        List<Models.Device> devices = TestSupport.await(repository.getDevices());
        long uniqueIds = devices.stream().map(device -> device.id).distinct().count();
        assertEquals(devices.size(), uniqueIds);
    }

    @Test public void createDevice_isAvailableForNextBooking() {
        int before = TestSupport.await(repository.getDevices()).size();
        Models.Device created = TestSupport.await(repository.createDevice("Pixel 9", "PX-123"));
        List<Models.Device> devices = TestSupport.await(repository.getDevices());
        assertEquals(before + 1, devices.size());
        assertTrue(devices.stream().anyMatch(device -> device.id.equals(created.id)
                && device.model.equals("Pixel 9") && device.serial.equals("PX-123")));
    }

    @Test public void createDevice_allowsEmptySerial() {
        Models.Device created = TestSupport.await(repository.createDevice("Pixel 9", ""));
        assertEquals("", created.serial);
        assertEquals("Pixel 9", created.displayName());
    }

    /**
     * Проверяет положительную начальную цену каждой услуги.
     */
    @Test public void getServices_allHavePositivePrice() {
        List<Models.Service> services = TestSupport.await(repository.getServices());
        assertFalse(services.isEmpty());
        for (Models.Service service : services) {
            assertTrue(service.id, service.priceFrom > 0);
        }
    }

    /**
     * Проверяет статус найденной активной заявки.
     */
    @Test public void getActiveRequest_returnsInProgressRequestOrNull() {
        Models.RepairRequest active = TestSupport.await(repository.getActiveRequest());
        if (active != null) {
            assertEquals(Models.RequestStatus.IN_PROGRESS, active.status);
        }
    }

    /**
     * Проверяет непустые значения справочников формы записи.
     */
    @Test public void branches_dates_times_areNotBlank() {
        assertFalse(repository.branches().isEmpty());
        assertFalse(repository.dates().isEmpty());
        assertFalse(repository.times().isEmpty());
        repository.branches().forEach(value -> assertFalse(value.isBlank()));
        repository.dates().forEach(value -> assertFalse(value.isBlank()));
        repository.times().forEach(value -> assertTrue(value.matches("\\d{2}:\\d{2}")));
    }

    /**
     * Проверяет добавление подтверждённой заявки в начало списка.
     */
    @Test public void createBooking_addsConfirmedRequestAtTop() {
        List<Models.RepairRequest> before = List.copyOf(TestSupport.await(repository.getRequests()));
        Models.Booking booking = new Models.Booking("MacBook Pro 14\"", "Ремонт экрана",
                "Сервисный центр на Ленина", "Не включается", "Сегодня, 22 октября", "13:00");

        Models.Booking created = TestSupport.await(repository.createBooking(booking));

        assertSame("Репозиторий возвращает ту же запись", booking, created);
        List<Models.RepairRequest> after = TestSupport.await(repository.getRequests());
        assertEquals(before.size() + 1, after.size());
        Models.RepairRequest newest = after.get(0);
        assertEquals(Models.RequestStatus.CONFIRMED, newest.status);
        assertEquals(booking.serviceName, newest.title);
        assertEquals(booking.deviceModel, newest.deviceModel);
        assertEquals(booking.date + " \u00B7 " + booking.time, newest.readyAt);
        assertNull(newest.closedAt);
        assertTrue("Номер заявки в формате TF-N", newest.id.matches("TF-\\d+"));
        assertEquals(booking.deviceModel,
                ru.techfix.mobile.data.OrderCatalog.find(newest.id).device);
    }

    /**
     * Проверяет различие номеров у последовательно созданных записей.
     */
    @Test public void createBooking_successiveNumbersAreUnique() {
        Models.Booking first = new Models.Booking("iPhone 14 Pro", "Диагностика",
                "Выездной мастер", "", "Завтра, 23 октября", "11:00");
        Models.Booking second = new Models.Booking("ASUS ROG G15", "Чистка системы охлаждения",
                "Филиал на Советской", "пыль", "Суббота, 24 октября", "17:00");

        TestSupport.await(repository.createBooking(first));
        TestSupport.await(repository.createBooking(second));

        // Две новые заявки должны быть первыми и иметь разные номера.
        List<Models.RepairRequest> requests = TestSupport.await(repository.getRequests());
        Models.RepairRequest newest = requests.get(0);
        Models.RepairRequest previous = requests.get(1);
        assertEquals(second.serviceName, newest.title);
        assertEquals(first.serviceName, previous.title);
        assertNotEquals("Номера новых заявок должны различаться", newest.id, previous.id);
        long uniqueIds = requests.stream().map(request -> request.id).distinct().count();
        assertEquals("Номера заявок не должны повторяться", requests.size(), uniqueIds);
    }

    /**
     * Проверяет ошибку future при создании записи из {@code null}.
     */
    @Test public void createBooking_withNull_completesExceptionally() {
        CompletableFuture<Models.Booking> future = repository.createBooking(null);

        // Ожидание future гарантирует, что фоновая задача уже завершилась,
        // поэтому список заявок можно сравнивать до и после.
        assertThrows(java.util.concurrent.ExecutionException.class, future::get);

        List<Models.RepairRequest> requests = TestSupport.await(repository.getRequests());
        assertEquals("При ошибке новая заявка не добавляется",
                FakeData.REQUESTS.size(), requests.size());
    }

    /**
     * Проверяет, что действие выбрасывает исключение ожидаемого типа.
     * @param expected ожидаемый класс исключения
     * @param action действие для выполнения
     * @param <E> тип ожидаемого исключения
     */
    private static <E extends Throwable> void assertThrows(Class<E> expected, ThrowingCallable action) {
        try {
            action.run();
        } catch (Throwable actual) {
            if (expected.isInstance(actual)) return;
            throw new AssertionError("Ожидалось " + expected.getName() + ", получено " + actual, actual);
        }
        throw new AssertionError("Ожидалось исключение " + expected.getName());
    }

    /** Действие, которое может выбросить проверяемое исключение. */
    private interface ThrowingCallable {

        /**
         * Выполняет действие, способное выбросить проверяемое исключение.
         * @throws Exception ошибка действия
         */
        void run() throws Exception;
    }

    /**
     * Проверяет, что отдельные запросы не блокируются предыдущими операциями.
     */
    @Test public void requests_areNotBlockedByPreviousCalls() {
        assertNotEquals(0, TestSupport.await(repository.getRequests()).size());
        assertNotNull(TestSupport.await(repository.getUser()));
    }
}
