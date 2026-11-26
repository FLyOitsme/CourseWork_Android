package ru.techfix.security;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TokenCodecTest {
    private static final String SECRET = "0123456789abcdef0123456789abcdef";
    @Test void issuesAndVerifiesOwnerAndRole() {
        TokenCodec codec = new TokenCodec(SECRET);
        String token = codec.issue("demo", TokenCodec.Role.CUSTOMER, 60);
        assertEquals(new TokenCodec.Principal("demo", TokenCodec.Role.CUSTOMER), codec.verify(token));
        assertThrows(IllegalArgumentException.class, () -> codec.verify(token + "x"));
    }
    @Test void expiresAtDeadline() {
        Clock start = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
        String token = new TokenCodec(SECRET, start).issue("demo", TokenCodec.Role.CUSTOMER, 60);
        Clock deadline = Clock.fixed(Instant.parse("2026-01-01T00:01:00Z"), ZoneOffset.UTC);
        assertThrows(IllegalArgumentException.class, () -> new TokenCodec(SECRET, deadline).verify(token));
    }
    @Test void rejectsShortSecret() {
        assertThrows(IllegalArgumentException.class, () -> new TokenCodec("short"));
    }
}
