package ru.techfix.gateway;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Разрешает браузерные запросы API только с настроенных источников. */
@Configuration
class CorsConfiguration implements WebMvcConfigurer {
    private final String[] origins;
    /** Разбивает заданный через запятую список разрешённых источников. */
    CorsConfiguration(@Value("${techfix.allowed-origins}") String origins) {
        this.origins = origins.split(",");
    }
    /** Применяет правила CORS ко всем маршрутам API. */
    @Override public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/api/v1/**").allowedOrigins(origins)
                .allowedMethods("GET", "POST", "PATCH", "DELETE", "OPTIONS")
                .allowedHeaders("Authorization", "Content-Type");
    }
}
