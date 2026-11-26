package ru.techfix.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.server.ResponseStatusException;

@Component
public class AccessControl {
    private final TokenCodec tokens;

    public AccessControl(@Value("${techfix.token-secret}") String secret) {
        tokens = new TokenCodec(secret);
    }

    public TokenCodec.Principal require(TokenCodec.Role role) {
        TokenCodec.Principal principal = principal();
        if (principal.role() != role) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        return principal;
    }

    public TokenCodec.Principal requireOwnerOrStaff(String customerId) {
        TokenCodec.Principal principal = principal();
        if (principal.role() != TokenCodec.Role.STAFF && principal.role() != TokenCodec.Role.SERVICE &&
                !(principal.role() == TokenCodec.Role.CUSTOMER && principal.subject().equals(customerId)))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        return principal;
    }

    public TokenCodec.Principal principal() {
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        HttpServletRequest request = attributes.getRequest();
        String header = request.getHeader("Authorization");
        if (header == null || !header.startsWith("Bearer "))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        try { return tokens.verify(header.substring(7)); }
        catch (IllegalArgumentException error) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid bearer token");
        }
    }
}
