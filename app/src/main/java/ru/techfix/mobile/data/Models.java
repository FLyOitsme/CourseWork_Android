package ru.techfix.mobile.data;

public final class Models {

    /** Событие изменения заказа с постоянным серверным идентификатором. */
    public record OrderEvent(String id, String orderId, String type, String message, long createdAt) {}

    public static final class User {
        public final String name;
        public final String phone;
        public final int clientSince;
        public final int balance;

        /**
         * Создаёт неизменяемые сведения о клиенте.
         * @param name отображаемое имя клиента
         * @param phone контактный телефон
         * @param clientSince год начала обслуживания
         * @param balance бонусный баланс клиента
         */
        public User(String name, String phone, int clientSince, int balance) {
            this.name = name;
            this.phone = phone;
            this.clientSince = clientSince;
            this.balance = balance;
        }
    }

    public static final class Device {
        public final String id;
        public final String model;
        public final String serial;
        public final boolean primary;

        /**
         * Создаёт описание устройства клиента.
         * Этот вариант помечает устройство как неосновное.
         * @param id уникальный идентификатор для выбора в форме
         * @param model отображаемое название модели
         * @param serial серийный номер
         */
        public Device(String id, String model, String serial) {
            this(id, model, serial, false);
        }

        /**
         * Создаёт описание устройства клиента.
         * Признак {@code primary} определяет, выделяется ли устройство как основное.
         * @param id уникальный идентификатор для выбора в форме
         * @param model отображаемое название модели
         * @param serial серийный номер
         * @param primary признак основного устройства
         */
        public Device(String id, String model, String serial, boolean primary) {
            this.id = id;
            this.model = model;
            this.serial = serial;
            this.primary = primary;
        }
    }

    public static final class Service {
        public final String id;
        public final String name;
        public final int priceFrom;
        public final String description;

        /**
         * Создаёт элемент каталога услуг.
         * @param id идентификатор услуги для формы записи
         * @param name отображаемое название
         * @param priceFrom начальная стоимость в рублях
         * @param description краткое описание работ
         */
        public Service(String id, String name, int priceFrom, String description) {
            this.id = id;
            this.name = name;
            this.priceFrom = priceFrom;
            this.description = description;
        }
    }

    public enum RequestStatus {
        CONFIRMED,
        IN_PROGRESS,
        DONE,
        CANCELLED
    }

    public static final class RepairRequest {
        public final String id;
        public final String title;
        public final String deviceModel;
        public final RequestStatus status;
        public final String readyAt;
        public final String closedAt;

        /**
         * Создаёт снимок заявки на ремонт.
         * @param id номер заявки
         * @param title название работ
         * @param deviceModel модель устройства
         * @param status текущий статус заявки
         * @param readyAt ожидаемое время готовности или {@code null}
         * @param closedAt дата закрытия или {@code null}
         */
        public RepairRequest(String id, String title, String deviceModel, RequestStatus status,
                             String readyAt, String closedAt) {
            this.id = id;
            this.title = title;
            this.deviceModel = deviceModel;
            this.status = status;
            this.readyAt = readyAt;
            this.closedAt = closedAt;
        }
    }

    public static final class Booking {
        public final String deviceModel;
        public final String serviceName;
        public final String branch;
        public final String note;
        public final String date;
        public final String time;

        /**
         * Сохраняет выбранные клиентом параметры записи на ремонт.
         * @param deviceModel отображаемая модель устройства
         * @param serviceName отображаемое название услуги
         * @param branch выбранный филиал
         * @param note комментарий клиента мастеру
         * @param date выбранная дата визита
         * @param time выбранное время визита
         */
        public Booking(String deviceModel, String serviceName, String branch,
                       String note, String date, String time) {
            this.deviceModel = deviceModel;
            this.serviceName = serviceName;
            this.branch = branch;
            this.note = note;
            this.date = date;
            this.time = time;
        }
    }

    /**
     * Запрещает создание экземпляра класса, объединяющего модели данных.
     */
    private Models() {}
}
