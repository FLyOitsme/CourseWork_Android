package ru.techfix.admin;

import java.io.BufferedReader;
import java.io.Console;
import java.io.IOException;
import java.io.PrintStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import tools.jackson.databind.JsonNode;

/**
 * Интерактивное текстовое меню сотрудника сервисного центра.
 * Ввод, вывод и HTTP-клиент передаются в конструктор: меню можно проверять
 * без реального терминала, а пароль скрывается, если доступен системный Console.
 */
final class AdminConsole {
    private final AdminApi api;
    private final BufferedReader input;
    private final PrintStream out;
    private final Console terminal;

    /** Подключает HTTP-адаптер, поток ввода, вывода и системный терминал. */
    AdminConsole(AdminApi api, BufferedReader input, PrintStream out, Console terminal) {
        this.api = api; this.input = input; this.out = out; this.terminal = terminal;
    }

    /** Запрашивает вход, затем выполняет выбранные действия до команды выхода или EOF. */
    void run() {
        out.println("TechFix — консоль сотрудника");
        try {
            authenticate();
            while (true) {
                menu();
                String choice = ask("Действие: ");
                if (choice.equals("0")) { out.println("До свидания."); return; }
                try { execute(choice); }
                catch (AdminApi.ApiException error) {
                    out.println("Ошибка: " + error.getMessage());
                    if (error.status() == 401) {
                        out.println("Сеанс завершён. Войдите снова.");
                        authenticate();
                    }
                } catch (IllegalArgumentException | IllegalStateException error) {
                    out.println("Ошибка: " + error.getMessage());
                }
                out.println();
            }
        } catch (EndOfInput ignored) {
            out.println("\nВвод завершён.");
        }
    }

    /** Повторяет запрос учётных данных до успешного входа сотрудника. */
    private void authenticate() {
        while (true) {
            String phone = ask("Логин сотрудника [staff]: ");
            if (phone.isBlank()) phone = "staff";
            String password = password();
            try {
                api.login(phone, password);
                out.println("Вход выполнен.\n");
                return;
            } catch (AdminApi.ApiException | IllegalStateException error) {
                out.println("Ошибка входа: " + error.getMessage());
            }
        }
    }

    /** Печатает доступные сотруднику команды и номера пунктов. */
    private void menu() {
        out.println("1  Клиенты                  2  Профиль и устройства");
        out.println("3  Каталог и филиалы        4  Свободные интервалы");
        out.println("5  Все заявки               6  Заявка по ID");
        out.println("7  Изменить статус          8  Все счета");
        out.println("9  Выставить счёт          10  Счёт по ID");
        out.println("11 Уведомления клиента     12  Оплатить счёт");
        out.println("0  Выход");
    }

    /** Вызывает только маршруты, доступные роли STAFF, и печатает результат. */
    private void execute(String choice) {
        switch (choice) {
            case "1" -> printRows(api.customers(), "id", "name", "phone", "balance");
            case "2" -> {
                String id = required("ID клиента: ");
                print(api.customer(id));
                out.println("Устройства:");
                printRows(api.devices(id), "id", "model", "serial", "primary");
            }
            case "3" -> {
                out.println("Услуги:");
                printRows(api.services(), "id", "name", "priceFrom", "description");
                out.println("Филиалы:");
                printRows(api.branches(), "id", "name");
            }
            case "4" -> {
                String branch = required("ID филиала: ");
                LocalDate date;
                try { date = LocalDate.parse(required("Дата (ГГГГ-ММ-ДД): ")); }
                catch (DateTimeParseException error) {
                    throw new IllegalArgumentException("Дата должна иметь формат ГГГГ-ММ-ДД", error);
                }
                printRows(api.slots(branch, date), "masterId", "visitAt", "available");
            }
            case "5" -> printRows(api.requests(), "id", "customerId", "deviceModel", "serviceName",
                    "branchName", "visitAt", "status");
            case "6" -> print(api.request(required("ID заявки: ")));
            case "7" -> changeStatus();
            case "8" -> printRows(api.invoices(), "id", "requestId", "customerId", "amountCents", "status");
            case "9" -> createInvoice();
            case "10" -> print(api.invoice(required("ID счёта: ")));
            case "11" -> printRows(api.notifications(required("ID клиента: ")),
                    "id", "requestId", "type", "message", "status");
            case "12" -> payInvoice();
            default -> out.println("Неизвестная команда. Выберите номер из меню.");
        }
    }

    /** Проверяет допустимый переход статуса и отправляет изменение заявки. */
    private void changeStatus() {
        String id = required("ID заявки: ");
        String current = api.request(id).path("status").asText();
        out.println("Текущий статус: " + current);
        String target = switch (current) {
            case "CONFIRMED" -> switch (required("1 — IN_PROGRESS, 2 — CANCELLED: ")) {
                case "1" -> "IN_PROGRESS";
                case "2" -> "CANCELLED";
                default -> throw new IllegalArgumentException("Выберите 1 или 2");
            };
            case "IN_PROGRESS" -> "DONE";
            default -> throw new IllegalArgumentException("Заявка уже закрыта");
        };
        if ("DONE".equals(target)) out.println("Заявка будет завершена.");
        print(api.changeStatus(id, target));
    }

    /** Проверяет завершение заявки, вводит суммы и выставляет счёт. */
    private void createInvoice() {
        String requestId = required("ID завершённой заявки: ");
        JsonNode request = api.request(requestId);
        if (!"DONE".equals(request.path("status").asText()))
            throw new IllegalArgumentException("Счёт можно выставить только для заявки DONE");
        String customerId = request.path("customerId").asText();
        out.println("Клиент: " + customerId);
        long labor = moneyCents(required("Стоимость работы, ₽: "), false);
        long parts = moneyCents(required("Стоимость запчастей, ₽: "), true);
        print(api.createInvoice(requestId, customerId, labor, parts));
    }

    /** Показывает счёт и запрашивает явное подтверждение оплаты. */
    private void payInvoice() {
        String id = required("ID счёта: ");
        JsonNode invoice = api.invoice(id);
        print(invoice);
        if ("PAID".equals(invoice.path("status").asText())) {
            out.println("Счёт уже оплачен.");
            return;
        }
        if (!"ДА".equals(ask("Инициировать оплату у настроенного провайдера? Введите ДА: "))) {
            out.println("Оплата отменена.");
            return;
        }
        print(api.payInvoice(id));
    }

    /** Преобразует введённую сумму рублей в целое количество копеек без округления. */
    static long moneyCents(String value, boolean allowZero) {
        try {
            long cents = new BigDecimal(value.replace(',', '.')).setScale(2, RoundingMode.UNNECESSARY)
                    .movePointRight(2).longValueExact();
            if (cents < 0 || (!allowZero && cents == 0))
                throw new IllegalArgumentException("Стоимость должна быть положительной; запчасти могут стоить 0 ₽");
            return cents;
        } catch (NumberFormatException | ArithmeticException error) {
            throw new IllegalArgumentException("Введите неотрицательную сумму с точностью до копейки", error);
        }
    }

    /** Печатает выбранные поля каждой строки JSON-массива. */
    private void printRows(JsonNode rows, String... fields) {
        if (!rows.isArray() || rows.isEmpty()) { out.println("Записей нет."); return; }
        for (JsonNode row : rows) {
            StringBuilder line = new StringBuilder();
            for (String field : fields) {
                if (!line.isEmpty()) line.append(" | ");
                line.append(field).append(": ").append(row.path(field).asText("—"));
            }
            out.println(line);
        }
    }

    /** Выводит один JSON-объект в читаемом формате. */
    private void print(JsonNode value) { out.println(value.toPrettyString()); }

    /** Читает обязательное поле и отклоняет пустое значение. */
    private String required(String prompt) {
        String value = ask(prompt).strip();
        if (value.isEmpty()) throw new IllegalArgumentException("Поле обязательно");
        return value;
    }

    /** Читает пароль скрыто через терминал, если он доступен. */
    private String password() {
        if (terminal != null) {
            char[] chars = terminal.readPassword("Пароль: ");
            if (chars == null) throw new EndOfInput();
            try { return new String(chars); }
            finally { java.util.Arrays.fill(chars, '\0'); }
        }
        return ask("Пароль (ввод виден): ");
    }

    /** Показывает подсказку и читает одну строку до EOF. */
    private String ask(String prompt) {
        out.print(prompt);
        out.flush();
        try {
            String value = input.readLine();
            if (value == null) throw new EndOfInput();
            return value;
        } catch (IOException error) { throw new IllegalStateException("Ошибка чтения консоли", error); }
    }

    /** Сигнализирует о завершении ввода для выхода из меню. */
    private static final class EndOfInput extends RuntimeException {}
}
