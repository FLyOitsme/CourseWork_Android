package ru.techfix.mobile.data;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/** Репозиторий с локальными данными для демонстрации интерфейса и UI-тестов. */
public final class FakeTechFixRepository implements TechFixRepository, AutoCloseable {

    static final long DELAY_READ_MS = 150;
    static final long DELAY_CREATE_BOOKING_MS = 400;

    private static final AtomicInteger INSTANCES = new AtomicInteger();

    private final List<Models.OrderEvent> events = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final List<Models.Device> devices = new java.util.concurrent.CopyOnWriteArrayList<>(FakeData.DEVICES);

    /** Возвращает события, созданные демонстрационными записями. */
    @Override public CompletableFuture<List<Models.OrderEvent>> getOrderEvents() {
        return async(DELAY_READ_MS, () -> List.copyOf(events));
    }

    private final ExecutorService executor = Executors.newFixedThreadPool(2);

    private final int requestBase =
            1050 + Math.abs(INSTANCES.getAndIncrement() * 1000) % 1000;

    /**
     * Запускает получение результата в фоновом пуле после демонстрационной задержки.
     * Прерывание ожидания восстанавливает флаг потока; исключение поставщика завершает результат с ошибкой.
     * @param delayMs длительность задержки в миллисекундах
     * @param supplier операция, вычисляющая результат после задержки
     * @param <T> тип результата операции
     * @return future с результатом или с ошибкой, если пул уже закрыт
     */
    private <T> CompletableFuture<T> async(long delayMs, Supplier<T> supplier) {
        try {
            return CompletableFuture.supplyAsync(() -> {
                try { Thread.sleep(delayMs); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
                return supplier.get();
            }, executor);
        } catch (RejectedExecutionException closed) {
            return CompletableFuture.failedFuture(new IllegalStateException(
                    "FakeTechFixRepository уже закрыт: пул потоков остановлен", closed));
        }
    }

    /**
     * Асинхронно загружает демонстрационный профиль клиента с задержкой чтения.
     * @return future с запрошенными данными; после закрытия репозитория завершается с ошибкой
     */
    @Override public CompletableFuture<Models.User> getUser() {
        return async(DELAY_READ_MS, () -> FakeData.USER);
    }

    /**
     * Асинхронно загружает демонстрационный список устройств клиента с задержкой чтения.
     * @return future с запрошенными данными; после закрытия репозитория завершается с ошибкой
     */
    @Override public CompletableFuture<List<Models.Device>> getDevices() {
        return async(DELAY_READ_MS, () -> List.copyOf(devices));
    }

    /** Добавляет устройство в демонстрационный профиль на время работы приложения. */
    @Override public CompletableFuture<Models.Device> createDevice(String model, String serial) {
        return async(DELAY_READ_MS, () -> {
            Models.Device device = new Models.Device(java.util.UUID.randomUUID().toString(),
                    model.trim(), serial.trim());
            devices.add(device);
            return device;
        });
    }

    /**
     * Асинхронно загружает демонстрационный каталог услуг с задержкой чтения.
     * @return future с запрошенными данными; после закрытия репозитория завершается с ошибкой
     */
    @Override public CompletableFuture<List<Models.Service>> getServices() {
        return async(DELAY_READ_MS, () -> FakeData.SERVICES);
    }

    /**
     * Асинхронно загружает с задержкой список демонстрационных и недавно созданных заявок.
     * @return future с запрошенными данными; после закрытия репозитория завершается с ошибкой
     */
    @Override public CompletableFuture<List<Models.RepairRequest>> getRequests() {
        return async(DELAY_READ_MS, () -> FakeData.REQUESTS);
    }

    /**
     * Ищет первую заявку со статусом {@link Models.RequestStatus#IN_PROGRESS} в общем списке.
     * @return future с найденной заявкой или {@code null}, если заявок в работе нет
     */
    @Override public CompletableFuture<Models.RepairRequest> getActiveRequest() {
        return getRequests().thenApply(list -> list.stream()
                .filter(request -> request.status == Models.RequestStatus.IN_PROGRESS)
                .findFirst().orElse(null));
    }

    /**
     * Возвращает неизменяемый демонстрационный список филиалов для формы записи.
     * @return доступные значения в порядке отображения
     */
    @Override public List<String> branches() { return FakeData.BRANCHES; }

    /**
     * Возвращает неизменяемый демонстрационный список дат для формы записи.
     * @return доступные значения в порядке отображения
     */
    @Override public List<String> dates() {
        LocalDate today = LocalDate.now(Models.WORKSHOP_ZONE);
        return List.of(today.toString(), today.plusDays(1).toString(), today.plusDays(2).toString());
    }

    /**
     * Возвращает неизменяемый демонстрационный список интервалов времени для формы записи.
     * @return доступные значения в порядке отображения
     */
    @Override public List<String> times() { return FakeData.TIMES; }

    /**
     * Асинхронно создаёт подтверждённую заявку по данным записи.
     * Новая заявка помещается в начало списка заявок и каталога заказов; исходный объект записи возвращается без изменений.
     * @param booking выбранные устройство, услуга, филиал, дата и время; {@code null} завершает future с ошибкой
     * @return future с переданной записью после сохранения
     */
    @Override public CompletableFuture<Models.Booking> createBooking(Models.Booking booking) {
        return async(DELAY_CREATE_BOOKING_MS, () -> {
            Models.Booking value = Objects.requireNonNull(booking);
            int number = requestBase + FakeData.REQUESTS.size();
            OffsetDateTime visitAt = null;
            if (dates().contains(value.date) && times().contains(value.time)) {
                visitAt = LocalDate.parse(value.date).atTime(LocalTime.parse(value.time))
                        .atZone(Models.WORKSHOP_ZONE).toOffsetDateTime();
            }
            Models.RepairRequest request = new Models.RepairRequest(
                    "TF-" + number, value.serviceName, value.deviceModel,
                    Models.RequestStatus.CONFIRMED, value.date + " \u00B7 " + value.time, null, visitAt, value.branch);
            FakeData.REQUESTS.add(0, request);
            OrderCatalog.addBooking(request);
            events.add(0, new Models.OrderEvent(java.util.UUID.randomUUID().toString(), request.id,
                    "CONFIRMED", "Запись на ремонт подтверждена", System.currentTimeMillis()));
            return value;
        });
    }

    /**
     * Останавливает приём новых фоновых задач репозитория.
     * Уже запущенные операции завершаются штатно; последующие запросы возвращают future с ошибкой.
     */
    @Override public void close() { executor.shutdown(); }
}
