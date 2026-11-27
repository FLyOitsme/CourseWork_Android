package ru.techfix.payment;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Проверяет перенос старого ID счёта в публичный ключ при миграции. */
class InvoiceKeyMigrationTest {
    @Test void legacyInvoiceIdStillResolvesToPublicId() throws Exception {
        String url = "jdbc:h2:mem:invoice-migration-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1";
        Flyway.configure().dataSource(url, "sa", "").locations("classpath:db/migration")
                .target(MigrationVersion.fromVersion("1")).load().migrate();
        try (Connection connection = DriverManager.getConnection(url, "sa", "");
                Statement statement = connection.createStatement()) {
            statement.executeUpdate("INSERT INTO invoices (id, request_id, customer_id, labor_cents, "
                    + "parts_cents, amount_cents, status, version) "
                    + "VALUES ('legacy-invoice', 'legacy-request', 'demo', 100, 0, 100, 'PENDING', 0)");
        }

        Flyway.configure().dataSource(url, "sa", "").locations("classpath:db/migration").load().migrate();
        try (Connection connection = DriverManager.getConnection(url, "sa", "");
                Statement statement = connection.createStatement();
                ResultSet row = statement.executeQuery(
                        "SELECT internal_id, public_id FROM invoices WHERE public_id = 'legacy-invoice'")) {
            assertTrue(row.next());
            assertTrue(row.getLong("internal_id") > 0);
            assertEquals("legacy-invoice", row.getString("public_id"));
            assertFalse(row.next());
        }
    }
}
