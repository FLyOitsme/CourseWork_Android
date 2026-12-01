package ru.techfix.mobile.data;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Демо-данные для автономного режима и экранов без подключённого backend. */
public final class FakeData {

    public static final Models.User USER =
            new Models.User("Сергей Иванов", "+7 (999) 000-00-00", 2025, 640);

    public static final List<Models.Device> DEVICES = Collections.unmodifiableList(Arrays.asList(
            new Models.Device("mac", "MacBook Pro 14\"", "C02X1234", true),
            new Models.Device("iphone", "iPhone 14 Pro", "F2LQ9876"),
            new Models.Device("asus", "ASUS ROG G15", "ROG2025")));

    public static final List<Models.Service> SERVICES = Collections.unmodifiableList(Arrays.asList(
            new Models.Service("diag", "Диагностика устройства", 1500, "Проверка основных узлов и поиск неисправности"),
            new Models.Service("battery", "Замена аккумулятора", 4200, "Установка оригинальной батареи"),
            new Models.Service("clean", "Чистка системы охлаждения", 2500, "Удаление пыли и профилактика перегрева"),
            new Models.Service("screen", "Ремонт экрана", 6900, "Замена повреждённого дисплея")));

    public static final List<String> BRANCHES = Collections.unmodifiableList(Arrays.asList(
            "Сервисный центр на Ленина", "Филиал на Советской", "Выездной мастер"));

    public static final List<String> DATES = Collections.unmodifiableList(Arrays.asList(
            "Сегодня, 22 октября", "Завтра, 23 октября", "Суббота, 24 октября"));

    public static final List<String> TIMES = Collections.unmodifiableList(Arrays.asList(
            "11:00", "13:00", "15:30", "17:00"));

    public static final List<Models.RepairRequest> REQUESTS = new CopyOnWriteArrayList<>(Arrays.asList(
            new Models.RepairRequest("TF-1048", "Замена аккумулятора", "MacBook Pro 14\"",
                    Models.RequestStatus.IN_PROGRESS, "25 октября", null),
            new Models.RepairRequest("TF-1012", "Диагностика", "iPhone 14 Pro",
                    Models.RequestStatus.DONE, null, "22 сентября 2026"),
            new Models.RepairRequest("TF-0984", "Чистка системы", "ASUS ROG G15",
                    Models.RequestStatus.DONE, null, "10 августа 2026")));

    /**
     * Запрещает создание экземпляра класса со статическими демонстрационными данными.
     */
    private FakeData() {}
}
