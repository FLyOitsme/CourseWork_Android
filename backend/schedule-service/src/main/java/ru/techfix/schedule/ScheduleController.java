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

@RestController
@RequestMapping("/api/v1/schedule")
public class ScheduleController {
    static final List<LocalTime> TIMES = List.of(LocalTime.of(11, 0), LocalTime.of(13, 0),
            LocalTime.of(15, 30), LocalTime.of(17, 0));
    private final MasterRepository masters;
    private final ReservationRepository reservations;
    private final AccessControl access;
    private final ZoneId zone;

    ScheduleController(MasterRepository masters, ReservationRepository reservations,
            AccessControl access, @Value("${techfix.schedule-zone:Europe/Moscow}") String zone) {
        this.masters = masters; this.reservations = reservations;
        this.access = access; this.zone = ZoneId.of(zone);
    }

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

    @DeleteMapping("/reservations/{requestId}")
    public ResponseEntity<Void> release(@PathVariable String requestId) {
        access.require(TokenCodec.Role.SERVICE);
        if (!reservations.existsById(requestId)) return ResponseEntity.noContent().build();
        reservations.deleteById(requestId);
        return ResponseEntity.noContent().build();
    }

    private static ReservationView view(Reservation value) {
        return new ReservationView(value.id, value.branchId, value.masterId, value.visitAt);
    }

    public record NewReservation(@NotBlank String requestId, @NotBlank String branchId,
            @NotNull @Future OffsetDateTime visitAt) {}
    public record ReservationView(String requestId, String branchId, String masterId, OffsetDateTime visitAt) {}
    public record SlotView(String masterId, OffsetDateTime visitAt, boolean available) {}
}

@Entity @Table(name = "masters")
class Master {
    @Id String id;
    String branchId;
    String name;
    protected Master() {}
    Master(String id, String branchId, String name) {
        this.id = id; this.branchId = branchId; this.name = name;
    }
}

@Entity @Table(name = "reservations")
class Reservation {
    @Id String id;
    String branchId;
    String masterId;
    OffsetDateTime visitAt;
    protected Reservation() {}
    Reservation(String id, String branchId, String masterId, OffsetDateTime visitAt) {
        this.id = id; this.branchId = branchId; this.masterId = masterId; this.visitAt = visitAt;
    }
}

interface MasterRepository extends JpaRepository<Master, String> {
    java.util.Optional<Master> findByBranchId(String branchId);
}

interface ReservationRepository extends JpaRepository<Reservation, String> {
    boolean existsByBranchIdAndVisitAt(String branchId, OffsetDateTime visitAt);
}

@org.springframework.context.annotation.Configuration
class ScheduleSeed {
    @Bean CommandLineRunner seedMasters(MasterRepository masters) {
        return args -> {
            if (masters.count() == 0) masters.saveAll(List.of(
                    new Master("master-lenina", "lenina", "Мастер на Ленина"),
                    new Master("master-sovetskaya", "sovetskaya", "Мастер на Советской"),
                    new Master("master-visit", "visit", "Выездной мастер")));
        };
    }
}
