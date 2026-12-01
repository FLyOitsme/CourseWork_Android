package ru.techfix.schedule;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Future;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import ru.techfix.security.AccessControl;
import ru.techfix.security.TokenCodec;

/** Показывает свободные интервалы и резервирует время мастера. */
@RestController
@RequestMapping("/api/v1/schedule")
public class ScheduleController {
    static final List<LocalTime> TIMES = List.of(LocalTime.of(11, 0), LocalTime.of(13, 0),
            LocalTime.of(15, 30), LocalTime.of(17, 0));
    private final MasterRepository masters;
    private final ReservationRepository reservations;
    private final AccessControl access;
    private final ZoneId zone;

    /** Настраивает хранилища, доступ и часовой пояс расписания. */
    ScheduleController(MasterRepository masters, ReservationRepository reservations,
            AccessControl access, @Value("${techfix.schedule-zone:Europe/Moscow}") String zone) {
        this.masters = masters; this.reservations = reservations;
        this.access = access; this.zone = ZoneId.of(zone);
    }

    /**
     * Показывает занятость интервалов филиала на дату в ближайшие семь дней.
     * @param branchId идентификатор филиала
     * @param date дата визита в часовом поясе расписания
     * @return интервалы с признаком доступности
     */
    @GetMapping("/slots")
    public List<SlotView> slots(@RequestParam String branchId, @RequestParam LocalDate date) {
        Master master = masters.findByBranchId(branchId).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown branch"));
        if (date.isBefore(LocalDate.now(zone)) || date.isAfter(LocalDate.now(zone).plusDays(7)))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Date must be within seven days");
        return TIMES.stream().map(time -> {
            OffsetDateTime at = date.atTime(time).atZone(zone).toOffsetDateTime();
            return new SlotView(master.id, at, at.isAfter(OffsetDateTime.now())
                    && !reservations.existsByBranchIdAndVisitAt(branchId, at));
        }).toList();
    }

    /**
     * Резервирует свободный интервал для заявки от внутреннего сервиса.
     * Повтор команды с тем же идентификатором заявки возвращает существующую бронь.
     * @param input идентификатор заявки, филиал и время визита
     * @return созданная или уже существующая бронь
     */
    @PostMapping("/reservations")
    public ResponseEntity<ReservationView> reserve(@Valid @RequestBody NewReservation input) {
        access.require(TokenCodec.Role.SERVICE);
        Master master = masters.findByBranchId(input.branchId()).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown branch"));
        if (!TIMES.contains(input.visitAt().atZoneSameInstant(zone).toLocalTime())
                || input.visitAt().atZoneSameInstant(zone).toLocalDate().isAfter(LocalDate.now(zone).plusDays(7)))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported slot");
        Reservation existing = reservations.findById(input.requestId()).orElse(null);
        if (existing != null) {
            if (existing.branchId.equals(input.branchId()) && existing.visitAt.isEqual(input.visitAt()))
                return ResponseEntity.ok(view(existing));
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Request has another reservation");
        }
        try {
            Reservation saved = reservations.saveAndFlush(new Reservation(input.requestId(),
                    input.branchId(), master.id, input.visitAt()));
            return ResponseEntity.status(HttpStatus.CREATED).body(view(saved));
        } catch (DataIntegrityViolationException error) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Slot already booked", error);
        }
    }

    /**
     * Освобождает бронь заявки; повторное удаление тоже возвращает HTTP 204.
     * @param requestId идентификатор заявки, для которой удаляется бронь
     * @return пустой ответ HTTP 204
     */
    @DeleteMapping("/reservations/{requestId}")
    public ResponseEntity<Void> release(@PathVariable String requestId) {
        access.require(TokenCodec.Role.SERVICE);
        if (!reservations.existsById(requestId)) return ResponseEntity.noContent().build();
        reservations.deleteById(requestId);
        return ResponseEntity.noContent().build();
    }

    /** Преобразует сохранённую бронь в ответ API. */
    private static ReservationView view(Reservation value) {
        return new ReservationView(value.id, value.branchId, value.masterId, value.visitAt);
    }

    /**
     * Проверяемые данные запроса на бронирование.
     * @param requestId идентификатор заявки и будущей брони
     * @param branchId филиал визита
     * @param visitAt будущее время визита с часовым поясом
     */
    public record NewReservation(@NotBlank String requestId, @NotBlank String branchId,
            @NotNull @Future OffsetDateTime visitAt) {}
    /**
     * Подтверждённое бронирование с назначенным мастером.
     * @param requestId идентификатор заявки
     * @param branchId филиал визита
     * @param masterId назначенный мастер
     * @param visitAt время визита с часовым поясом
     */
    public record ReservationView(String requestId, String branchId, String masterId, OffsetDateTime visitAt) {}
    /**
     * Интервал расписания и его доступность.
     * @param masterId мастер интервала
     * @param visitAt время начала
     * @param available {@code true}, если интервал можно забронировать
     */
    public record SlotView(String masterId, OffsetDateTime visitAt, boolean available) {}
}

/** Мастер, закреплённый за филиалом. */
@Entity @Table(name = "masters")
class Master {
    @Id String id;
    String branchId;
    String name;
    /** Создаёт запись мастера; пустой конструктор используется JPA. */
    protected Master() {}
    /** Создаёт мастера, закреплённого за определённым филиалом. */
    Master(String id, String branchId, String name) {
        this.id = id; this.branchId = branchId; this.name = name;
    }
}

/** Занятый интервал филиала и мастера. */
@Entity @Table(name = "reservations")
class Reservation {
    @Id String id;
    String branchId;
    String masterId;
    OffsetDateTime visitAt;
    /** Создаёт бронь времени; пустой конструктор используется JPA. */
    protected Reservation() {}
    /** Создаёт бронь интервала для мастера в указанном филиале. */
    Reservation(String id, String branchId, String masterId, OffsetDateTime visitAt) {
        this.id = id; this.branchId = branchId; this.masterId = masterId; this.visitAt = visitAt;
    }
}

/** Находит мастера по филиалу. */
interface MasterRepository extends JpaRepository<Master, String> {
    /** Находит мастера, закреплённого за указанным филиалом. */
    java.util.Optional<Master> findByBranchId(String branchId);
}

/** Проверяет занятость интервала и хранит бронирования. */
interface ReservationRepository extends JpaRepository<Reservation, String> {
    /** Проверяет занятость интервала филиала перед бронированием. */
    boolean existsByBranchIdAndVisitAt(String branchId, OffsetDateTime visitAt);
}

/** Добавляет демонстрационных мастеров при первом запуске. */
@org.springframework.context.annotation.Configuration
class ScheduleSeed {
    /** Создаёт по одному мастеру на филиал в пустом справочнике. */
    @Bean CommandLineRunner seedMasters(MasterRepository masters) {
        return args -> {
            if (masters.count() == 0) masters.saveAll(List.of(
                    new Master("master-lenina", "lenina", "Мастер на Ленина"),
                    new Master("master-sovetskaya", "sovetskaya", "Мастер на Советской"),
                    new Master("master-visit", "visit", "Выездной мастер")));
        };
    }
}
