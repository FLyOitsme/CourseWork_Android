package ru.techfix.catalog;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.List;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.NOT_FOUND;

/** Отдаёт справочники услуг и филиалов для формы записи. */
@RestController
@RequestMapping("/api/v1")
public class CatalogController {
    private final ServiceRepository services;
    private final BranchRepository branches;

    /** Подключает хранилища услуг и филиалов. */
    CatalogController(ServiceRepository services, BranchRepository branches) {
        this.services = services; this.branches = branches;
    }

    /**
     * Возвращает услуги в алфавитном порядке названий.
     * @return список доступных услуг
     */
    @GetMapping("/services")
    public List<ServiceView> services() {
        return services.findAllByOrderByNameAsc().stream().map(CatalogController::view).toList();
    }

    /**
     * Находит услугу по идентификатору.
     * @param id идентификатор услуги
     * @return сведения об услуге
     */
    @GetMapping("/services/{id}")
    public ServiceView service(@PathVariable String id) {
        return view(services.findById(id)
                .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Service not found")));
    }

    /**
     * Возвращает филиалы в алфавитном порядке названий.
     * @return список доступных филиалов
     */
    @GetMapping("/branches")
    public List<BranchView> branches() {
        return branches.findAllByOrderByNameAsc().stream().map(CatalogController::view).toList();
    }

    /**
     * Находит филиал по идентификатору.
     * @param id идентификатор филиала
     * @return сведения о филиале
     */
    @GetMapping("/branches/{id}")
    public BranchView branch(@PathVariable String id) {
        return view(branches.findById(id)
                .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Branch not found")));
    }

    /** Преобразует запись БД в ответ API услуги. */
    private static ServiceView view(ServiceEntity value) {
        return new ServiceView(value.id, value.name, value.priceFrom, value.description);
    }
    /** Преобразует запись БД в ответ API филиала. */
    private static BranchView view(BranchEntity value) { return new BranchView(value.id, value.name); }

    /**
     * Услуга с минимальной стоимостью в рублях.
     * @param id идентификатор услуги для создания заявки
     * @param name название для интерфейса клиента
     * @param priceFrom начальная стоимость в рублях
     * @param description краткое описание работ
     */
    public record ServiceView(String id, String name, int priceFrom, String description) {}
    /**
     * Филиал, доступный для записи.
     * @param id идентификатор филиала
     * @param name отображаемое название филиала
     */
    public record BranchView(String id, String name) {}
}

/** Сохранённая услуга ремонта. */
@Entity @Table(name = "repair_services")
class ServiceEntity {
    @Id String id;
    String name;
    int priceFrom;
    String description;
    /** Создаёт запись услуги; пустой конструктор используется JPA. */
    protected ServiceEntity() {}
    /** Создаёт услугу каталога с начальной ценой и описанием. */
    ServiceEntity(String id, String name, int priceFrom, String description) {
        this.id = id; this.name = name; this.priceFrom = priceFrom; this.description = description;
    }
}

/** Сохранённый филиал. */
@Entity @Table(name = "branches")
class BranchEntity {
    @Id String id;
    String name;
    /** Создаёт запись филиала; пустой конструктор используется JPA. */
    protected BranchEntity() {}
    /** Создаёт филиал с постоянным идентификатором и названием. */
    BranchEntity(String id, String name) { this.id = id; this.name = name; }
}

/** Запросы услуг с сортировкой по названию. */
interface ServiceRepository extends JpaRepository<ServiceEntity, String> {
    /** Возвращает записи каталога в порядке названий. */
    List<ServiceEntity> findAllByOrderByNameAsc();
}
/** Запросы филиалов с сортировкой по названию. */
interface BranchRepository extends JpaRepository<BranchEntity, String> {
    /** Возвращает записи каталога в порядке названий. */
    List<BranchEntity> findAllByOrderByNameAsc();
}

/** Наполняет пустой каталог демонстрационными данными. */
@org.springframework.context.annotation.Configuration
class CatalogSeed {
    /** Создаёт услуги и филиалы только в пустых справочниках. */
    @Bean CommandLineRunner seedCatalog(ServiceRepository services, BranchRepository branches) {
        return args -> {
            if (services.count() == 0) services.saveAll(List.of(
                    new ServiceEntity("diag", "Диагностика устройства", 1500, "Проверка основных узлов и поиск неисправности"),
                    new ServiceEntity("battery", "Замена аккумулятора", 4200, "Установка новой батареи"),
                    new ServiceEntity("clean", "Чистка системы охлаждения", 2500, "Удаление пыли и профилактика перегрева"),
                    new ServiceEntity("screen", "Ремонт экрана", 6900, "Замена повреждённого дисплея")));
            if (branches.count() == 0) branches.saveAll(List.of(
                    new BranchEntity("lenina", "Сервисный центр на Ленина"),
                    new BranchEntity("sovetskaya", "Филиал на Советской"),
                    new BranchEntity("visit", "Выездной мастер")));
        };
    }
}
