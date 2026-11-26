package ru.techfix.request;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** Запускает сервис заявок и фоновую доставку событий. */
@SpringBootApplication
@org.springframework.scheduling.annotation.EnableScheduling
@org.springframework.context.annotation.Import(ru.techfix.security.AccessControl.class)
public class RequestApplication {
    /** Создаёт конфигурацию приложения для Spring Boot. */
    public RequestApplication() {}

    /**
     * Запускает Spring Boot сервис заявок.
     * @param args аргументы командной строки Spring Boot
     */
    public static void main(String[] args) { SpringApplication.run(RequestApplication.class, args); }
}
