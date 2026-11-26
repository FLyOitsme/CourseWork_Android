package ru.techfix.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Выдаёт и проверяет короткие токены доступа с подписью HMAC-SHA256. */
public final class TokenCodec {
    private final byte[] secret;
    private final Clock clock;

    /**
     * Создаёт кодек с системными часами.
     * @param secret общий секрет сервисов длиной не менее 32 символов
     */
    public TokenCodec(String secret) { this(secret, Clock.systemUTC()); }

    /**
     * Создаёт кодек с заданными часами для воспроизводимой проверки срока действия.
     * @param secret общий секрет сервисов длиной не менее 32 символов
     * @param clock источник текущего времени
     */
    public TokenCodec(String secret, Clock clock) {
        if (secret == null || secret.length() < 32)
            throw new IllegalArgumentException("TECHFIX_TOKEN_SECRET must contain at least 32 characters");
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
        this.clock = clock;
    }

    /**
     * Подписывает токен для пользователя или внутреннего сервиса.
     * @param subject идентификатор владельца токена
     * @param role роль владельца
     * @param lifetimeSeconds срок действия в секундах
     * @return строка для заголовка Bearer
     */
    public String issue(String subject, Role role, long lifetimeSeconds) {
        if (subject == null || subject.isBlank() || subject.contains(":"))
            throw new IllegalArgumentException("Invalid subject");
        if (lifetimeSeconds <= 0) throw new IllegalArgumentException("Invalid lifetime");
        String payload = "v1:" + subject + ":" + role.name() + ":"
                + clock.instant().plusSeconds(lifetimeSeconds).getEpochSecond();
        String encoded = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(payload.getBytes(StandardCharsets.UTF_8));
        return encoded + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(sign(encoded));
    }

    /**
     * Проверяет подпись, формат и срок действия токена.
     * @param token строка токена без префикса Bearer
     * @return идентификатор и роль владельца
     * @throws IllegalArgumentException если токен повреждён или просрочен
     */
    public Principal verify(String token) {
        try {
            String[] parts = token.split("\\.", -1);
            if (parts.length != 2 || !MessageDigest.isEqual(sign(parts[0]),
                    Base64.getUrlDecoder().decode(parts[1]))) throw new IllegalArgumentException();
            String[] fields = new String(Base64.getUrlDecoder().decode(parts[0]),
                    StandardCharsets.UTF_8).split(":", -1);
            if (fields.length != 4 || !fields[0].equals("v1") || fields[1].isBlank()
                    || Instant.ofEpochSecond(Long.parseLong(fields[3])).isBefore(clock.instant())
                    || Instant.ofEpochSecond(Long.parseLong(fields[3])).equals(clock.instant()))
                throw new IllegalArgumentException();
            return new Principal(fields[1], Role.valueOf(fields[2]));
        } catch (RuntimeException error) {
            throw new IllegalArgumentException("Invalid or expired bearer token", error);
        }
    }

    /** Вычисляет подпись закодированной полезной нагрузки. */
    private byte[] sign(String value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return mac.doFinal(value.getBytes(StandardCharsets.UTF_8));
        } catch (Exception error) { throw new IllegalStateException("HMAC unavailable", error); }
    }

    /** Роли, которые могут быть записаны в токен. */
    public enum Role {
        /** Владелец собственных клиентских данных. */ CUSTOMER,
        /** Сотрудник, управляющий заявками и счетами. */ STAFF,
        /** Доверенный вызов между сервисами. */ SERVICE
    }
    /**
     * Проверенная идентичность из токена.
     * @param subject идентификатор клиента или сервиса
     * @param role выданная роль
     */
    public record Principal(String subject, Role role) {}
}
