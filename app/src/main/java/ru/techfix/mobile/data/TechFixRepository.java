package ru.techfix.mobile.data;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/** Контракт асинхронного доступа к данным клиента и операциям ремонта. */
public interface TechFixRepository {

    /**
     * Загружает сведения о клиенте.
     * @return future с запрошенными данными; ошибка загрузки передаётся через future
     */
    CompletableFuture<Models.User> getUser();

    /**
     * Загружает устройства клиента.
     * @return future с запрошенными данными; ошибка загрузки передаётся через future
     */
    CompletableFuture<List<Models.Device>> getDevices();

    /** Сохраняет новое устройство текущего клиента. */
    CompletableFuture<Models.Device> createDevice(String model, String serial);

    /**
     * Загружает доступные услуги.
     * @return future с запрошенными данными; ошибка загрузки передаётся через future
     */
    CompletableFuture<List<Models.Service>> getServices();

    /**
     * Загружает заявки на ремонт.
     * @return future с запрошенными данными; ошибка загрузки передаётся через future
     */
    CompletableFuture<List<Models.RepairRequest>> getRequests();

    /**
     * Загружает текущую заявку, находящуюся в работе.
     * @return future с заявкой либо с {@code null}, если активной заявки нет
     */
    CompletableFuture<Models.RepairRequest> getActiveRequest();

    /**
     * Предоставляет доступные филиалы для формы записи.
     * @return список значений в порядке показа пользователю
     */
    List<String> branches();

    /** Загружает филиалы без блокировки главного потока. */
    default CompletableFuture<List<String>> getBranches() {
        return CompletableFuture.completedFuture(branches());
    }

    /**
     * Предоставляет доступные даты для формы записи.
     * @return список значений в порядке показа пользователю
     */
    List<String> dates();

    /**
     * Предоставляет доступные интервалы времени для формы записи.
     * @return список значений в порядке показа пользователю
     */
    List<String> times();

    /**
     * Сохраняет запись на ремонт по выбранным параметрам.
     * @param booking данные записи, собранные формой
     * @return future с сохранённой записью; ошибка сохранения передаётся через future
     */
    CompletableFuture<Models.Booking> createBooking(Models.Booking booking);

    /** Загружает события заказов текущего клиента, начиная с самых новых. */
    CompletableFuture<List<Models.OrderEvent>> getOrderEvents();

    /** Возвращает заказы для экранов списка и главной страницы. */
    default CompletableFuture<List<RepairOrder>> getOrders() {
        return CompletableFuture.completedFuture(OrderCatalog.all());
    }

    /** Возвращает подробности одного заказа. */
    default CompletableFuture<RepairOrder> getOrder(String id) {
        return CompletableFuture.completedFuture(OrderCatalog.find(id));
    }
}
