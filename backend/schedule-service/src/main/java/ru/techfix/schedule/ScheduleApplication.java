package ru.techfix.schedule;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** Запускает сервис доступных интервалов и бронирований. */
@SpringBootApplication
@org.springframework.context.annotation.Import(ru.techfix.security.AccessControl.class)
public class ScheduleApplication {
    /** Создаёт конфигурацию приложения для Spring Boot. */
    public ScheduleApplication() {}

    /**
     * Запускает Spring Boot сервис расписания.
     * @param args аргументы командной строки Spring Boot
     */
    public static void main(String[] args) { SpringApplication.run(ScheduleApplication.class, args); }
}
