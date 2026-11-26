package ru.techfix.payment;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Точка входа сервиса счетов и оплаты.
 * Spring Boot создаёт HTTP-контроллер, JPA-репозиторий и адаптер провайдера.
 */
@SpringBootApplication
@org.springframework.context.annotation.Import(ru.techfix.security.AccessControl.class)
public class PaymentApplication {
    /** Создаёт конфигурацию приложения для Spring Boot. */
    public PaymentApplication() {}

    /**
     * Запускает Spring Boot и применяет миграции до приёма запросов.
     * @param args аргументы командной строки Spring Boot
     */
    public static void main(String[] args) { SpringApplication.run(PaymentApplication.class, args); }
}
