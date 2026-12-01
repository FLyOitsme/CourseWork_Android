package ru.techfix.admin;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

/**
 * Точка входа консоли сотрудника для работы с запущенным TechFix API.
 * Приложение не открывает собственный HTTP-порт и не обращается к базе напрямую:
 * все действия проходят через gateway и те же проверки прав, что у других клиентов.
 */
public final class AdminCliApplication {
    /** Запрещает создание экземпляра класса с точкой входа CLI. */
    private AdminCliApplication() {}

    /**
     * Создаёт HTTP-клиент и запускает интерактивное меню.
     * Первый аргумент задаёт адрес gateway; иначе используется переменная
     * {@code TECHFIX_API_URL} или локальный порт 8079.
     * @param args необязательный адрес gateway
     */
    public static void main(String[] args) {
        String url = args.length > 0 ? args[0]
                : System.getenv().getOrDefault("TECHFIX_API_URL", "http://localhost:8079");
        AdminApi api = new AdminApi(url);
        AdminConsole console = new AdminConsole(api,
                new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8)),
                new PrintStream(System.out, true, StandardCharsets.UTF_8), System.console());
        console.run();
    }
}
