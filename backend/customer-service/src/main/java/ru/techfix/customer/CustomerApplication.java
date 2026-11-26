package ru.techfix.customer;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** Запускает сервис профилей клиентов и их устройств. */
@SpringBootApplication
@org.springframework.context.annotation.Import(ru.techfix.security.AccessControl.class)
public class CustomerApplication {
    /** Создаёт конфигурацию приложения для Spring Boot. */
    public CustomerApplication() {}

    /**
     * Запускает Spring Boot сервис клиентов.
     * @param args аргументы командной строки Spring Boot
     */
    public static void main(String[] args) { SpringApplication.run(CustomerApplication.class, args); }
}
