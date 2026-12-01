package ru.techfix.mobile;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import ru.techfix.mobile.data.FakeData;
import ru.techfix.mobile.data.Models;
import ru.techfix.mobile.data.TechFixRepository;

/**
 * Подменяемый репозиторий для тестов ViewModel.
 *
 * <p>Позволяет управлять исходом вызовов: {@link #failAll()} и
 * {@link #failBooking()} переводят соответствующие future в завершившееся
 * исключение, а {@link #pendAll()} — оставляет их незавершёнными, чтобы
 * проверить промежуточное состояние {@code LOADING}/{@code submitting}.
 * Все созданные записи сохраняются в {@link #createdBookings}.
 *
 * <p>Справочники {@link #getDevices()} и {@link #getServices()} намеренно
 * игнорируют {@link Outcome}: их {@code BookingViewModel} читает синхронно,
 * и незавершённая future заблокировала бы тест до таймаута.
 */
class FakeRepository implements TechFixRepository {

    /** По умолчанию тестовая лента пуста. */
    @Override public CompletableFuture<List<Models.OrderEvent>> getOrderEvents() {
        return CompletableFuture.completedFuture(List.of());
    }

    /** Результат будущих запросов к данным. */
    enum Outcome { SUCCESS, FAILURE, PENDING }

    private Outcome dataOutcome = Outcome.SUCCESS;
    private Outcome bookingOutcome = Outcome.SUCCESS;

    /** Записи, переданные в {@link #createBooking}. */
    final List<Models.Booking> createdBookings = new CopyOnWriteArrayList<>();
    /** Счётчик обращений к {@link #createBooking}. */
    int createBookingCalls;

    /**
     * Переключает ответы тестового репозитория на ошибку для запросов данных.
     */
    void failAll() { dataOutcome = Outcome.FAILURE; }

    /**
     * Переключает создание записи на ответ с ошибкой.
     */
    void failBooking() { bookingOutcome = Outcome.FAILURE; }

    /**
     * Оставляет запросы данных незавершёнными для проверки состояния загрузки.
     */
    void pendAll() { dataOutcome = Outcome.PENDING; }

    /**
     * Формирует future с результатом, ошибкой или без завершения согласно тестовому режиму.
     * @param outcome режим ответа репозитория
     * @param value результат для успешного режима
     * @param <T> тип результата
     * @return future, соответствующая выбранному режиму
     */
    private <T> CompletableFuture<T> respond(Outcome outcome, T value) {
        return switch (outcome) {
            case SUCCESS -> CompletableFuture.completedFuture(value);
            case FAILURE -> {
                CompletableFuture<T> failed = new CompletableFuture<>();
                failed.completeExceptionally(new IllegalStateException("backend unavailable"));
                yield failed;
            }
            case PENDING -> new CompletableFuture<>();
        };
    }

    /**
     * Возвращает тестовые данные клиента с настроенным режимом ответа.
     * @return future с данными, ошибкой или ожидающая без завершения
     */
    @Override public CompletableFuture<Models.User> getUser() {
        return respond(dataOutcome, FakeData.USER);
    }

    /**
     * Немедленно возвращает тестовые устройства независимо от настроенного режима ошибки.
     * Это позволяет мастеру записи синхронно получить справочник без ожидания.
     * @return завершённая future со списком устройств
     */
    @Override public CompletableFuture<List<Models.Device>> getDevices() {
        // Справочники завершаются всегда и сразу: BookingViewModel ожидает их
        // синхронно, поэтому PENDING здесь привёл бы к блокировке теста.
        return CompletableFuture.completedFuture(FakeData.DEVICES);
    }

    @Override public CompletableFuture<Models.Device> createDevice(String model, String serial) {
        return CompletableFuture.completedFuture(new Models.Device("new-device", model, serial));
    }

    /**
     * Немедленно возвращает тестовые услуги независимо от настроенного режима ошибки.
     * Это позволяет мастеру записи синхронно получить справочник без ожидания.
     * @return завершённая future со списком услуг
     */
    @Override public CompletableFuture<List<Models.Service>> getServices() {
        return CompletableFuture.completedFuture(FakeData.SERVICES);
    }

    /**
     * Возвращает тестовые данные заявок с настроенным режимом ответа.
     * @return future с данными, ошибкой или ожидающая без завершения
     */
    @Override public CompletableFuture<List<Models.RepairRequest>> getRequests() {
        return respond(dataOutcome, FakeData.REQUESTS);
    }

    /**
     * Возвращает тестовые данные активной заявки с настроенным режимом ответа.
     * @return future с данными, ошибкой или ожидающая без завершения
     */
    @Override public CompletableFuture<Models.RepairRequest> getActiveRequest() {
        Models.RepairRequest active = null;
        for (Models.RepairRequest request : FakeData.REQUESTS) {
            if (request.status == Models.RequestStatus.IN_PROGRESS) { active = request; break; }
        }
        return respond(dataOutcome, active);
    }

    /**
     * Предоставляет тестовый список филиалов для формы записи.
     * @return значения, используемые проверками ViewModel
     */
    @Override public List<String> branches() { return new ArrayList<>(FakeData.BRANCHES); }

    /**
     * Предоставляет тестовый список дат для формы записи.
     * @return копия демонстрационных дат
     */
    @Override public List<String> dates() { return new ArrayList<>(FakeData.DATES); }

    /**
     * Предоставляет тестовый список времени для формы записи.
     * @return неизменяемый список демонстрационных интервалов
     */
    @Override public List<String> times() { return Collections.unmodifiableList(FakeData.TIMES); }

    /**
     * Регистрирует вызов создания записи и отвечает согласно настроенному режиму.
     * @param booking запись, переданная из формы
     * @return future с записью либо тестовой ошибкой
     */
    @Override public CompletableFuture<Models.Booking> createBooking(Models.Booking booking) {
        createBookingCalls++;
        createdBookings.add(booking);
        return respond(bookingOutcome, booking);
    }
}
