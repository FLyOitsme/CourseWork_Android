package ru.techfix.auth;

import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.web.server.ResponseStatusException;
import ru.techfix.security.TokenCodec;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:auth-test;DB_CLOSE_DELAY=-1")
class AuthControllerTest {
    @Autowired AuthController controller;
    @Autowired AccountRepository accounts;
    @Autowired Validator validator;

    @Test void loginIssuesOwnerTokenAndRejectsWrongPassword() {
        AuthController.AuthView login = controller.login(
                new AuthController.Credentials("+7 (999) 000-00-00", "demo-password"));
        assertEquals("demo", login.customerId());
        assertEquals(TokenCodec.Role.CUSTOMER, login.role());
        assertEquals("demo", new TokenCodec("local-development-secret-change-before-deployment")
                .verify(login.accessToken()).subject());
        assertThrows(ResponseStatusException.class, () -> controller.login(
                new AuthController.Credentials("+7 (999) 000-00-00", "wrong-password")));
    }

    @Test void registrationHashesPasswordAndRejectsDuplicatePhone() {
        AuthController.Credentials input = new AuthController.Credentials("+70001234567", "strong-password");
        AuthController.AuthView result = controller.register(input);
        assertNotEquals("strong-password", accounts.findById(result.customerId()).orElseThrow().passwordHash);
        assertEquals(result.customerId(), controller.login(input).customerId());
        assertThrows(ResponseStatusException.class, () -> controller.register(input));
    }

    @Test void seededStaffUsesDocumentedLogin() {
        AuthController.AuthView staff = controller.login(
                new AuthController.Credentials("staff", "staff-password"));
        assertEquals("staff", staff.customerId());
        assertEquals(TokenCodec.Role.STAFF, staff.role());
        assertEquals("staff", accounts.findById("staff").orElseThrow().phone);
    }

    @Test void rejectsOversizedCredentialsBeforePasswordHashing() {
        assertFalse(validator.validate(new AuthController.Credentials("x".repeat(65), "strong-password")).isEmpty());
        assertFalse(validator.validate(new AuthController.Credentials("staff", "x".repeat(129))).isEmpty());
    }
}
