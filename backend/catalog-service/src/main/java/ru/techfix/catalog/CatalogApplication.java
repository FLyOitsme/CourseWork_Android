package ru.techfix.catalog;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** Запускает сервис справочников услуг и филиалов. */
@SpringBootApplication
public class CatalogApplication {
    /** Создаёт конфигурацию приложения для Spring Boot. */
    public CatalogApplication() {}

    /**
     * Запускает Spring Boot сервис каталога.
     * @param args аргументы командной строки Spring Boot
     */
    public static void main(String[] args) { SpringApplication.run(CatalogApplication.class, args); }
}
