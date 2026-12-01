package ru.techfix.mobile.data;

/** Данные заказа, которые отображаются в списке и карточке ремонта. */
public final class RepairOrder {
    public final String id;
    public final String device;
    public final String problem;
    public final String status;
    public final String price;
    public final String master;
    public final String received;
    public final String ready;
    public final int progress;

    /**
     * Создаёт данные заказа, которые отображаются в списке и на экране подробностей.
     * @param id номер заказа
     * @param device модель устройства
     * @param problem описание неисправности или работы
     * @param status отображаемый статус
     * @param price отображаемая стоимость
     * @param master имя назначенного мастера
     * @param received дата получения устройства
     * @param ready дата готовности или визита
     * @param progress процент завершения ремонта
     */
    public RepairOrder(String id, String device, String problem, String status,
            String price, String master, String received, String ready, int progress) {
        this.id = id;
        this.device = device;
        this.problem = problem;
        this.status = status;
        this.price = price;
        this.master = master;
        this.received = received;
        this.ready = ready;
        this.progress = progress;
    }
}
