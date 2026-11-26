package ru.techfix.gateway;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** Запускает gateway без подключения к базе данных. */
@SpringBootApplication(exclude = org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration.class)
public class GatewayApplication {
    /** Создаёт конфигурацию приложения для Spring Boot. */
    public GatewayApplication() {}

    /**
     * Запускает Spring Boot gateway.
     * @param args аргументы командной строки Spring Boot
     */
    public static void main(String[] args) { SpringApplication.run(GatewayApplication.class, args); }
}
