package ru.techfix.auth;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.UUID;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import ru.techfix.security.TokenCodec;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {
    private final AccountRepository accounts;
    private final TokenCodec tokens;

    AuthController(AccountRepository accounts, @Value("${techfix.token-secret}") String secret) {
        this.accounts = accounts;
        this.tokens = new TokenCodec(secret);
    }

    @PostMapping("/register")
    public AuthView register(@Valid @RequestBody Credentials input) {
        if (accounts.existsByPhone(input.phone())) throw new ResponseStatusException(HttpStatus.CONFLICT);
        Account account = new Account(UUID.randomUUID().toString(), input.phone(),
                Passwords.hash(input.password()), TokenCodec.Role.CUSTOMER);
        try { accounts.saveAndFlush(account); }
        catch (DataIntegrityViolationException error) { throw new ResponseStatusException(HttpStatus.CONFLICT); }
        return view(account);
    }

    @PostMapping("/login")
    public AuthView login(@Valid @RequestBody Credentials input) {
        Account account = accounts.findByPhone(input.phone()).orElse(null);
        if (account == null || !Passwords.matches(input.password(), account.passwordHash))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid credentials");
        return view(account);
    }

    private AuthView view(Account account) {
        return new AuthView(account.id, account.role,
                tokens.issue(account.id, account.role, 3600), 3600);
    }

    public record Credentials(@NotBlank String phone, @NotBlank @Size(min = 8) String password) {}
    public record AuthView(String customerId, TokenCodec.Role role, String accessToken, long expiresIn) {}
}

@Entity @Table(name = "accounts")
class Account {
    @Id String id;
    @jakarta.persistence.Column(unique = true, nullable = false) String phone;
    @jakarta.persistence.Column(nullable = false) String passwordHash;
    @Enumerated(EnumType.STRING) TokenCodec.Role role;
    protected Account() {}
    Account(String id, String phone, String passwordHash, TokenCodec.Role role) {
        this.id = id; this.phone = phone; this.passwordHash = passwordHash; this.role = role;
    }
}

interface AccountRepository extends JpaRepository<Account, String> {
    java.util.Optional<Account> findByPhone(String phone);
    boolean existsByPhone(String phone);
}

final class Passwords {
    private static final SecureRandom RANDOM = new SecureRandom();
    private Passwords() {}

    static String hash(String password) {
        byte[] salt = new byte[16];
        RANDOM.nextBytes(salt);
        return Base64.getEncoder().encodeToString(salt) + ":" +
                Base64.getEncoder().encodeToString(derive(password, salt));
    }

    static boolean matches(String password, String encoded) {
        try {
            String[] parts = encoded.split(":", -1);
            if (parts.length != 2) return false;
            byte[] salt = Base64.getDecoder().decode(parts[0]);
            byte[] expected = Base64.getDecoder().decode(parts[1]);
            return java.security.MessageDigest.isEqual(expected, derive(password, salt));
        } catch (IllegalArgumentException error) { return false; }
    }

    private static byte[] derive(String password, byte[] salt) {
        PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, 120_000, 256);
        try { return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded(); }
        catch (Exception error) { throw new IllegalStateException(error); }
        finally { spec.clearPassword(); }
    }
}

@org.springframework.context.annotation.Configuration
class AuthSeed {
    @Bean CommandLineRunner seedAccounts(AccountRepository accounts,
            @Value("${techfix.demo-password}") String demoPassword,
            @Value("${techfix.staff-password}") String staffPassword) {
        return args -> {
            if (!accounts.existsById("demo")) accounts.save(new Account("demo", "+7 (999) 000-00-00",
                    Passwords.hash(demoPassword), TokenCodec.Role.CUSTOMER));
            if (!accounts.existsById("staff")) accounts.save(new Account("staff", "staff",
                    Passwords.hash(staffPassword), TokenCodec.Role.STAFF));
        };
    }
}
