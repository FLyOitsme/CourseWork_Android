package ru.techfix.request;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Проверяет сохранение внешних ссылок при замене первичного ключа старой БД. */
class RequestKeyMigrationTest {
    @Test void legacyOrderIdBecomesPublicIdAfterMigration() throws Exception {
        String url = "jdbc:h2:mem:request-migration-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1";
        Flyway.configure().dataSource(url, "sa", "").locations("classpath:db/migration")
                .target(MigrationVersion.fromVersion("2")).load().migrate();
        try (Connection connection = DriverManager.getConnection(url, "sa", "");
                Statement statement = connection.createStatement()) {
            statement.executeUpdate("INSERT INTO repair_requests (id, version) VALUES ('legacy-request', 0)");
        }

        Flyway.configure().dataSource(url, "sa", "").locations("classpath:db/migration").load().migrate();
        try (Connection connection = DriverManager.getConnection(url, "sa", "");
                Statement statement = connection.createStatement();
                ResultSet row = statement.executeQuery(
                        "SELECT internal_id, public_id FROM repair_requests WHERE public_id = 'legacy-request'")) {
            assertTrue(row.next());
            assertTrue(row.getLong("internal_id") > 0);
            assertEquals("legacy-request", row.getString("public_id"));
            assertFalse(row.next());
        }
    }
}
