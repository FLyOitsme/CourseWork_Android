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

@RestController
@RequestMapping("/api/v1")
public class CatalogController {
    private final ServiceRepository services;
    private final BranchRepository branches;

    CatalogController(ServiceRepository services, BranchRepository branches) {
        this.services = services; this.branches = branches;
    }

    @GetMapping("/services")
    public List<ServiceView> services() {
        return services.findAllByOrderByNameAsc().stream().map(CatalogController::view).toList();
    }

    @GetMapping("/services/{id}")
    public ServiceView service(@PathVariable String id) {
        return view(services.findById(id)
                .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Service not found")));
    }

    @GetMapping("/branches")
    public List<BranchView> branches() {
        return branches.findAllByOrderByNameAsc().stream().map(CatalogController::view).toList();
    }

    @GetMapping("/branches/{id}")
    public BranchView branch(@PathVariable String id) {
        return view(branches.findById(id)
                .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Branch not found")));
    }

    private static ServiceView view(ServiceEntity value) {
        return new ServiceView(value.id, value.name, value.priceFrom, value.description);
    }
    private static BranchView view(BranchEntity value) { return new BranchView(value.id, value.name); }

    public record ServiceView(String id, String name, int priceFrom, String description) {}
    public record BranchView(String id, String name) {}
}

@Entity @Table(name = "repair_services")
class ServiceEntity {
    @Id String id;
    String name;
    int priceFrom;
    String description;
    protected ServiceEntity() {}
    ServiceEntity(String id, String name, int priceFrom, String description) {
        this.id = id; this.name = name; this.priceFrom = priceFrom; this.description = description;
    }
}

@Entity @Table(name = "branches")
class BranchEntity {
    @Id String id;
    String name;
    protected BranchEntity() {}
    BranchEntity(String id, String name) { this.id = id; this.name = name; }
}

interface ServiceRepository extends JpaRepository<ServiceEntity, String> {
    List<ServiceEntity> findAllByOrderByNameAsc();
}
interface BranchRepository extends JpaRepository<BranchEntity, String> {
    List<BranchEntity> findAllByOrderByNameAsc();
}

@org.springframework.context.annotation.Configuration
class CatalogSeed {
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
