package ru.techfix.auth;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** Запускает сервис регистрации и выдачи токенов. */
@SpringBootApplication
public class AuthApplication {
    /** Создаёт конфигурацию приложения для Spring Boot. */
    public AuthApplication() {}

    /**
     * Запускает Spring Boot сервис авторизации.
     * @param args аргументы командной строки Spring Boot
     */
    public static void main(String[] args) { SpringApplication.run(AuthApplication.class, args); }
}
