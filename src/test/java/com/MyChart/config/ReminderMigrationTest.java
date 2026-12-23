package com.MyChart.config;

import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import java.sql.DriverManager;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class ReminderMigrationTest {
    @Test
    void upgradePreservesSentHistoryAndCancelsLegacyQueuedReminders() throws Exception {
        try (var connection = DriverManager.getConnection("jdbc:h2:mem:reminder-upgrade;MODE=PostgreSQL", "sa", "");
             var resources = new ClassLoaderResourceAccessor()) {
            JdbcTemplate jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            jdbc.execute("CREATE TABLE appointments (id UUID PRIMARY KEY, starts_at TIMESTAMP WITH TIME ZONE)");
            jdbc.execute("CREATE TABLE sms_messages (id UUID PRIMARY KEY, kind VARCHAR(30), status VARCHAR(20), "
                    + "dedupe_key VARCHAR(80), last_error VARCHAR(200))");
            UUID sent = UUID.randomUUID(), queued = UUID.randomUUID(), notice = UUID.randomUUID();
            UUID appointment = UUID.randomUUID();
            Instant start = Instant.parse("2026-12-24T08:30:00Z");
            jdbc.update("INSERT INTO appointments VALUES (?, ?)", appointment, Timestamp.from(start));
            jdbc.update("INSERT INTO sms_messages (id, kind, status, dedupe_key) VALUES (?, 'APPOINTMENT_REMINDER', 'SENT', ?)",
                    sent, "reminder:" + appointment);
            jdbc.update("INSERT INTO sms_messages (id, kind, status, dedupe_key) VALUES (?, 'APPOINTMENT_REMINDER', 'QUEUED', ?)",
                    queued, "reminder:" + UUID.randomUUID());
            jdbc.update("INSERT INTO sms_messages (id, kind, status, dedupe_key) VALUES (?, 'NOTICE', 'QUEUED', 'notice:synthetic')", notice);

            try (Liquibase liquibase = new Liquibase("db/changelog/db.changelog-reminder-lifecycle.yaml",
                    resources, new JdbcConnection(connection))) {
                liquibase.update(new Contexts(), new LabelExpression());
                assertEquals(appointment, jdbc.queryForObject("SELECT appointment_id FROM sms_messages WHERE id = ?", UUID.class, sent));
                assertEquals(start, jdbc.queryForObject("SELECT appointment_starts_at FROM sms_messages WHERE id = ?", Timestamp.class, sent).toInstant());
                assertEquals("SENT", jdbc.queryForObject("SELECT status FROM sms_messages WHERE id = ?", String.class, sent));
                assertEquals("CANCELLED", jdbc.queryForObject("SELECT status FROM sms_messages WHERE id = ?", String.class, queued));
                assertNull(jdbc.queryForObject("SELECT appointment_starts_at FROM sms_messages WHERE id = ?", Timestamp.class, queued));
                assertEquals("QUEUED", jdbc.queryForObject("SELECT status FROM sms_messages WHERE id = ?", String.class, notice));
            }
        }
    }
}
