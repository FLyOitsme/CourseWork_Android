package ru.techfix.catalog;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:catalog-test;DB_CLOSE_DELAY=-1")
class CatalogControllerTest {
    @Autowired CatalogController catalog;

    @Test void seededCatalogIsSortedAndContainsBookingReferences() {
        assertEquals(4, catalog.services().size());
        assertEquals("Замена аккумулятора", catalog.service("battery").name());
        assertEquals("Сервисный центр на Ленина", catalog.branch("lenina").name());
        assertEquals(3, catalog.branches().size());
    }

    @Test void unknownReferenceIsNotFound() {
        assertThrows(ResponseStatusException.class, () -> catalog.service("unknown"));
        assertThrows(ResponseStatusException.class, () -> catalog.branch("unknown"));
    }
}
