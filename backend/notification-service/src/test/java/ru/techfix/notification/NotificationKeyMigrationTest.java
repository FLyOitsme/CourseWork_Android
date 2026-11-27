package ru.techfix.notification;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Проверяет сохранение ID события при добавлении внутреннего ключа уведомления. */
class NotificationKeyMigrationTest {
    @Test void legacyEventIdRemainsPublicAfterMigration() throws Exception {
        String url = "jdbc:h2:mem:notification-migration-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1";
        Flyway.configure().dataSource(url, "sa", "").locations("classpath:db/migration")
                .target(MigrationVersion.fromVersion("1")).load().migrate();
        try (Connection connection = DriverManager.getConnection(url, "sa", "");
                Statement statement = connection.createStatement()) {
            statement.executeUpdate("INSERT INTO notifications (id, customer_id, request_id, "
                    + "type, message, status, attempts, created_at, next_attempt_at) "
                    + "VALUES ('legacy-event', 'demo', 'request-1', 'DONE', 'Готово', 'PENDING', 0, "
                    + "CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)");
        }

        Flyway.configure().dataSource(url, "sa", "").locations("classpath:db/migration").load().migrate();
        try (Connection connection = DriverManager.getConnection(url, "sa", "");
                Statement statement = connection.createStatement();
                ResultSet row = statement.executeQuery(
                        "SELECT internal_id, event_id FROM notifications WHERE event_id = 'legacy-event'")) {
            assertTrue(row.next());
            assertTrue(row.getLong("internal_id") > 0);
            assertEquals("legacy-event", row.getString("event_id"));
            assertFalse(row.next());
        }
    }
}
