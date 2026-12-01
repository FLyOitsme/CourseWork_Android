package ru.techfix.mobile.data;

import java.util.Arrays;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Объединяет новые заявки из текущего сеанса и демонстрационные заказы для экранов. */
public final class OrderCatalog {
    private static final List<RepairOrder> NEW_ORDERS = new CopyOnWriteArrayList<>();

    public static final List<RepairOrder> ORDERS = Collections.unmodifiableList(Arrays.asList(
            new RepairOrder("REP-2847", "MacBook Pro 14\"", "Не заряжается, замена MagSafe",
                    "В ремонте", "4 200 ₽", "Алексей К.", "20 сент", "24 сент", 65),
            new RepairOrder("REP-2831", "iPhone 14 Pro", "Замена дисплея",
                    "Готово", "8 900 ₽", "Дмитрий Р.", "18 сент", "22 сент", 100),
            new RepairOrder("REP-2819", "ASUS ROG G513", "Чистка системы охлаждения",
                    "Диагностика", "1 500 ₽", "Игорь В.", "22 сент", "25 сент", 20)));

    /**
     * Запрещает создание экземпляра статического каталога заказов.
     */
    private OrderCatalog() {}

    /**
     * Формирует снимок каталога: сначала новые записи, затем исходные демонстрационные заказы.
     * @return новый изменяемый список заказов в порядке отображения
     */
    public static List<RepairOrder> all() {
        List<RepairOrder> result = new ArrayList<>(NEW_ORDERS);
        result.addAll(ORDERS);
        return result;
    }

    /**
     * Преобразует подтверждённую заявку в заказ с нулевым прогрессом и помещает его в начало каталога.
     * @param request созданная заявка с номером, устройством и сроком визита
     */
    static void addBooking(Models.RepairRequest request) {
        NEW_ORDERS.add(0, new RepairOrder(request.id, request.deviceModel, request.title,
                "Подтверждено", "Уточняется", "Назначается", "Сегодня",
                request.readyAt == null ? "Уточняется" : request.readyAt, 0));
    }

    /**
     * Ищет заказ по номеру среди новых и демонстрационных записей.
     * @param id искомый номер заказа; при отсутствии совпадения используется первый демонстрационный заказ
     * @return найденный заказ либо первый демонстрационный заказ
     */
    public static RepairOrder find(String id) {
        for (RepairOrder order : all()) {
            if (order.id.equals(id)) return order;
        }
        return ORDERS.get(0);
    }
}
