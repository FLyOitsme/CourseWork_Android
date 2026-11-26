package ru.techfix.notification;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Запускает сервис уведомлений и фоновую доставку на webhook. */
@SpringBootApplication
@EnableScheduling
@org.springframework.context.annotation.Import(ru.techfix.security.AccessControl.class)
public class NotificationApplication {
    /** Создаёт конфигурацию приложения для Spring Boot. */
    public NotificationApplication() {}

    /**
     * Запускает Spring Boot сервис уведомлений.
     * @param args аргументы командной строки Spring Boot
     */
    public static void main(String[] args) { SpringApplication.run(NotificationApplication.class, args); }
}
