package com.MyChart;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Runs only against PostgreSQL (CI), where the append-only trigger exists. Leaves one synthetic row behind. */
@SpringBootTest
@EnabledIfEnvironmentVariable(named = "MYCHART_DB_URL", matches = "jdbc:postgresql:.*")
class AccessLogAppendOnlyPostgresTest {
    @Autowired private JdbcTemplate jdbc;

    @Test
    void theDatabaseRejectsUpdatesDeletesAndTruncation() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO access_events (id, occurred_at, action, outcome) VALUES (?, ?, 'PATIENT_VIEW', 'DENIED')",
                id, java.sql.Timestamp.from(Instant.now()));

        assertThrows(DataAccessException.class,
                () -> jdbc.update("UPDATE access_events SET outcome = 'ALLOWED' WHERE id = ?", id));
        assertThrows(DataAccessException.class, () -> jdbc.update("DELETE FROM access_events WHERE id = ?", id));
        assertThrows(DataAccessException.class, () -> jdbc.execute("TRUNCATE access_events"));
        assertEquals("DENIED", jdbc.queryForObject("SELECT outcome FROM access_events WHERE id = ?", String.class, id));
    }
}
