package ru.techfix.gateway;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.filter.OncePerRequestFilter;

/** Открывает статическую панель сотрудника на уже существующем gateway. */
@Controller
public class AdminPageController {
    /** Создаётся Spring MVC как контроллер без дополнительных зависимостей. */
    public AdminPageController() {}

    /**
     * Направляет короткий адрес панели на её индексный документ.
     * @return относительный путь перенаправления на статический HTML
     */
    @GetMapping({"/admin", "/admin/"})
    public String index() { return "redirect:/admin/index.html"; }
}

/** Защищает статические файлы панели строгой политикой браузера и отключает кэширование. */
@Component
class AdminPageHeaders extends OncePerRequestFilter {
    /** Применяет заголовки ко всем файлам панели, включая HTML, скрипт и стили. */
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain chain) throws ServletException, IOException {
        if (request.getRequestURI().startsWith("/admin")) {
            response.setHeader("Content-Security-Policy", "default-src 'none'; script-src 'self'; "
                    + "style-src 'self'; connect-src 'self'; img-src 'self'; base-uri 'none'; "
                    + "form-action 'self'; frame-ancestors 'none'");
            response.setHeader("X-Content-Type-Options", "nosniff");
            response.setHeader("Referrer-Policy", "no-referrer");
            response.setHeader("Cache-Control", "no-store");
        }
        chain.doFilter(request, response);
    }
}
