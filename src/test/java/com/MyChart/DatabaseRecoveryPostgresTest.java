package com.MyChart;

import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import liquibase.resource.CompositeResourceAccessor;
import liquibase.resource.DirectoryResourceAccessor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.env.MockEnvironment;
import com.MyChart.twostep.SecretBox;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** Opt-in drill: creates and removes only uniquely named databases on a loopback scratch server. */
@EnabledIfEnvironmentVariable(named = "MYCHART_RECOVERY_DB_URL", matches = "jdbc:postgresql:.*")
class DatabaseRecoveryPostgresTest {
    private static final String MASTER = "db/changelog/db.changelog-master.yaml";
    @TempDir Path temporary;
    private final List<String> databases = new ArrayList<>();
    private String adminUrl;
    private URI server;
    private String owner;
    private String app;
    private String password;
    private boolean rolesCreated;

    @BeforeEach
    void prepare() throws Exception {
        adminUrl = System.getenv("MYCHART_RECOVERY_DB_URL");
        server = URI.create(adminUrl.substring("jdbc:".length()));
        assertTrue(List.of("localhost", "127.0.0.1", "[::1]").contains(server.getHost()),
                "Recovery tests must use an explicitly provisioned loopback scratch server");
        assertNull(server.getQuery(), "Use environment variables, not URL parameters, for credentials");
        String suffix = UUID.randomUUID().toString().replace("-", "");
        owner = "recovery_owner_" + suffix;
        app = "recovery_app_" + suffix;
        password = UUID.randomUUID().toString();
        byte[] key = new byte[32];
        new java.security.SecureRandom().nextBytes(key);
        Files.write(temporary.resolve("separate-two-step.key"), key);
    }

    @AfterEach
    void clean() {
        JdbcTemplate admin = admin();
        for (String database : databases) admin.execute("DROP DATABASE " + quote(database) + " WITH (FORCE)");
        if (rolesCreated) {
            admin.execute("DROP ROLE " + quote(app));
            admin.execute("DROP ROLE " + quote(owner));
        }
    }

    @Test
    void cleanInstallAndRestorePreserveDataSequencesAndRestrictedPermissions() throws Exception {
        String source = createDatabase();
        migrate(source, MASTER);
        seed(source);
        verifyAndRestore(source);
    }

    @Test
    void nonemptyDashboardBaselineUpgradesAndRestoresWithoutLosingRelationships() throws Exception {
        String source = createDatabase();
        String master;
        try (var input = getClass().getClassLoader().getResourceAsStream(MASTER)) {
            assertNotNull(input);
            master = new String(input.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
        }
        int boundary = master.indexOf("  - include:\n      file: db/changelog/db.changelog-reminder-lifecycle.yaml");
        assertTrue(boundary > 0, "The baseline must stop at the pre-reliability dashboard schema");
        Files.writeString(temporary.resolve("baseline.yaml"), master.substring(0, boundary));
        migrate(source, "baseline.yaml");
        seed(source);
        List<String> existing = List.of("accounts", "account_two_step", "providers", "patients", "patient_provider_grants",
                "patient_identifiers", "conditions", "bills", "payments", "payment_events", "access_events");
        // Later changesets may add columns; the upgrade must leave every value that existed before unchanged.
        Map<String, List<String>> columns = new TreeMap<>();
        for (String table : existing) {
            columns.put(table, jdbc(source, owner).queryForList("SELECT column_name FROM information_schema.columns "
                    + "WHERE table_schema = 'public' AND table_name = ? ORDER BY ordinal_position", String.class, table));
        }
        Map<String, List<String>> before = snapshot(source, columns);
        migrate(source, MASTER);
        Map<String, List<String>> after = snapshot(source, columns);
        for (String table : existing) {
            assertEquals(before.get(table), after.get(table), "Upgrade changed existing " + table);
        }
        assertEquals(0, jdbc(source, owner).queryForObject(
                "SELECT count(*) FROM integration_resource_versions", Integer.class),
                "Upgrade must not fabricate historical source versions");
        assertEquals(0, jdbc(source, owner).queryForObject(
                "SELECT count(*) FROM facilities WHERE clinical_authority IS NOT NULL", Integer.class),
                "Legacy capability overrides must stay unset");
        verifyAndRestore(source);
    }

    private String createDatabase() throws Exception {
        String database = "mychart_recovery_" + UUID.randomUUID().toString().replace("-", "");
        admin().execute("CREATE DATABASE " + quote(database));
        databases.add(database);
        if (!rolesCreated) {
            String script = Files.readString(Path.of("deploy", "db-init", "10-roles.sh")).replace("\r\n", "\n");
            String sql = script.substring(script.indexOf("<<'SQL'") + 7, script.indexOf("\nSQL\n"));
            command(database, System.getenv("MYCHART_RECOVERY_DB_USER"), System.getenv("MYCHART_RECOVERY_DB_PASSWORD"),
                    sql, "psql", "-X", "-v", "ON_ERROR_STOP=1",
                    "-v", "owner=" + owner, "-v", "owner_password=" + password,
                    "-v", "app=" + app, "-v", "app_password=" + password, "-v", "db=" + database);
            rolesCreated = true;
        } else {
            admin().execute("ALTER DATABASE " + quote(database) + " OWNER TO " + quote(owner));
            JdbcTemplate setup = jdbc(database, System.getenv("MYCHART_RECOVERY_DB_USER"),
                    System.getenv("MYCHART_RECOVERY_DB_PASSWORD"));
            setup.execute("ALTER SCHEMA public OWNER TO " + quote(owner));
            setup.execute("REVOKE CREATE ON SCHEMA public FROM PUBLIC");
            setup.execute("REVOKE ALL ON DATABASE " + quote(database) + " FROM PUBLIC");
            setup.execute("GRANT CONNECT ON DATABASE " + quote(database) + " TO " + quote(app));
            setup.execute("GRANT USAGE ON SCHEMA public TO " + quote(app));
            setup.execute("ALTER DEFAULT PRIVILEGES FOR ROLE " + quote(owner)
                    + " IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO " + quote(app));
            setup.execute("ALTER DEFAULT PRIVILEGES FOR ROLE " + quote(owner)
                    + " IN SCHEMA public GRANT USAGE, SELECT ON SEQUENCES TO " + quote(app));
        }
        return database;
    }

    private void migrate(String database, String changelog) throws Exception {
        try (var connection = DriverManager.getConnection(url(database), owner, password);
             var resources = new CompositeResourceAccessor(new DirectoryResourceAccessor(temporary),
                     new ClassLoaderResourceAccessor());
             var liquibase = new Liquibase(changelog, resources, new JdbcConnection(connection))) {
            liquibase.update(new Contexts(), new LabelExpression());
        }
    }

    private void seed(String database) throws Exception {
        JdbcTemplate jdbc = jdbc(database, app);
        UUID account = UUID.randomUUID(), provider = UUID.randomUUID(), patient = UUID.randomUUID();
        UUID bill = UUID.randomUUID(), payment = UUID.randomUUID(), facility = UUID.randomUUID();
        jdbc.update("INSERT INTO accounts (id,email,password_hash,role,enabled) VALUES (?,?,'synthetic-not-a-login','PROVIDER',true)",
                account, "recovery@example.test");
        jdbc.update("INSERT INTO account_two_step (account_id,secret_ciphertext,enabled_at) VALUES (?,?,now())",
                account, secretBox(temporary.resolve("separate-two-step.key")).seal("SYNTHETICRECOVERYSECRET"));
        jdbc.update("INSERT INTO providers (id,display_name,created_at,account_id) VALUES (?,'Synthetic recovery doctor',now(),?)", provider, account);
        jdbc.update("INSERT INTO patients (id,given_name,family_name,date_of_birth,created_at,owner_provider_id) VALUES (?,'Synthetic','Recovery','1990-01-01',now(),?)", patient, provider);
        jdbc.update("INSERT INTO patient_provider_grants (id,patient_id,provider_id) VALUES (?,?,?)", UUID.randomUUID(), patient, provider);
        jdbc.update("INSERT INTO facilities (id,name,facility_type,ownership,region,city,status,record_system,created_at,updated_at) "
                + "VALUES (?,'Synthetic recovery facility','CLINIC','PRIVATE','Addis Ababa','Addis Ababa','ACTIVE','EXTERNAL',now(),now())", facility);
        jdbc.update("INSERT INTO patient_identifiers (id,patient_id,facility_id,identifier_system,identifier_value,created_at) "
                + "VALUES (?,?,?,'https://synthetic.example.test/mrn','recovery-patient',now())", UUID.randomUUID(), patient, facility);
        jdbc.update("INSERT INTO conditions (id,patient_id,name,status,source_facility_id,external_id,recorded_at,updated_at) "
                + "VALUES (?,?,'Synthetic imported condition','ACTIVE',?,'recovery-condition',now(),now())", UUID.randomUUID(), patient, facility);
        jdbc.update("INSERT INTO access_events (id,occurred_at,action,outcome,patient_id) VALUES (?,now(),'PATIENT_READ','ALLOWED',?)", UUID.randomUUID(), patient);
        jdbc.update("INSERT INTO bills (id,patient_id,issued_by_account_id,issuer_name,description,service_date,due_date,amount_santim,currency,status,created_at) "
                + "VALUES (?,?,?,'Synthetic','Recovery bill',current_date,current_date,12500,'ETB','DUE',now())", bill, patient, account);
        jdbc.update("INSERT INTO payments (id,bill_id,tx_ref,gateway,method,amount_santim,currency,status,started_by_account_id,created_at) "
                + "VALUES (?,?,?,'sandbox','CARD',12500,'ETB','PENDING',?,now())", payment, bill, UUID.randomUUID().toString(), account);
        jdbc.update("INSERT INTO payment_events (id,payment_id,event,occurred_at) VALUES (?,?,'STARTED',now())", UUID.randomUUID(), payment);
        jdbc.queryForObject("SELECT nextval('receipt_number_seq')", Long.class);
    }

    private void verifyAndRestore(String source) throws Exception {
        assertRestricted(source);
        Map<String, List<String>> expected = snapshot(source);
        Long sequence = jdbc(source, owner).queryForObject("SELECT last_value FROM receipt_number_seq", Long.class);
        Path dump = temporary.resolve("recovery.dump");
        Instant started = Instant.now();
        command(source, owner, password, null, "pg_dump", "--format=custom", "--file=" + dump);
        assertTrue(Files.size(dump) > 0);
        String restored = createDatabase();
        command(restored, owner, password, null, "pg_restore", "--exit-on-error", "--no-owner", dump.toString());
        assertEquals(expected, snapshot(restored), "Every public table must survive the backup/restore exactly");
        Path recoveredKey = temporary.resolve("recovered-two-step.key");
        Files.copy(temporary.resolve("separate-two-step.key"), recoveredKey);
        String ciphertext = jdbc(restored, app).queryForObject("SELECT secret_ciphertext FROM account_two_step", String.class);
        assertNotEquals("SYNTHETICRECOVERYSECRET", ciphertext);
        assertEquals("SYNTHETICRECOVERYSECRET", secretBox(recoveredKey).open(ciphertext),
                "Separately recovered encryption key must decrypt restored MFA data");
        assertEquals(sequence + 1, jdbc(restored, app).queryForObject("SELECT nextval('receipt_number_seq')", Long.class));
        assertRestricted(restored);
        migrate(restored, MASTER);
        assertEquals(expected, snapshot(restored), "Restarting Liquibase after restore must be a no-op");
        System.out.println("PostgreSQL synthetic dump/restore and reconciliation: "
                + Duration.between(started, Instant.now()).toMillis() + " ms; "
                + expected.size() + " tables. This is not an approved production RTO/RPO.");
    }

    private void assertRestricted(String database) {
        JdbcTemplate jdbc = jdbc(database, app);
        assertFalse(Boolean.TRUE.equals(jdbc.queryForObject("SELECT rolsuper OR rolcreatedb OR rolcreaterole FROM pg_roles WHERE rolname=current_user", Boolean.class)));
        assertThrows(org.springframework.dao.DataAccessException.class, () -> jdbc.execute("CREATE TABLE public.recovery_forbidden(id INT)"));
        assertThrows(org.springframework.dao.DataAccessException.class, () -> jdbc.execute("ALTER TABLE access_events DISABLE TRIGGER ALL"));
        for (String table : List.of("access_events", "payment_events")) {
            for (String statement : List.of("UPDATE " + table + " SET occurred_at=now()", "DELETE FROM " + table)) {
                var error = assertThrows(org.springframework.dao.DataAccessException.class, () -> jdbc.execute(statement));
                assertTrue(error.getMostSpecificCause().getMessage().contains("append-only"), error.getMessage());
            }
            var denied = assertThrows(org.springframework.dao.DataAccessException.class, () -> jdbc.execute("TRUNCATE " + table));
            assertEquals("42501", assertInstanceOf(java.sql.SQLException.class, denied.getMostSpecificCause()).getSQLState());
            var protectedHistory = assertThrows(org.springframework.dao.DataAccessException.class,
                    () -> jdbc(database, owner).execute("TRUNCATE " + table));
            assertTrue(protectedHistory.getMostSpecificCause().getMessage().contains("append-only"), protectedHistory.getMessage());
        }
        var duplicate = assertThrows(org.springframework.dao.DataAccessException.class, () -> jdbc.execute(
                "INSERT INTO payments (id,bill_id,tx_ref,gateway,method,amount_santim,currency,status,started_by_account_id,created_at) "
                        + "SELECT gen_random_uuid(),bill_id,'duplicate-recovery','sandbox','CARD',amount_santim,currency,'PENDING',started_by_account_id,now() FROM payments"));
        assertEquals("23505", assertInstanceOf(java.sql.SQLException.class, duplicate.getMostSpecificCause()).getSQLState());
    }

    /** The given columns of the given tables, so columns added by an upgrade are left out of the comparison. */
    private Map<String, List<String>> snapshot(String database, Map<String, List<String>> columns) {
        JdbcTemplate jdbc = jdbc(database, owner);
        Map<String, List<String>> rows = new TreeMap<>();
        columns.forEach((table, names) -> {
            String select = String.join(", ", names.stream().map(DatabaseRecoveryPostgresTest::quote).toList());
            rows.put(table, jdbc.queryForList("SELECT row_to_json(t)::text FROM (SELECT " + select + " FROM " + quote(table)
                    + ") t ORDER BY row_to_json(t)::text", String.class));
        });
        return rows;
    }

    private Map<String, List<String>> snapshot(String database) {
        JdbcTemplate jdbc = jdbc(database, owner);
        Map<String, List<String>> rows = new TreeMap<>();
        for (String table : jdbc.queryForList("SELECT tablename FROM pg_tables WHERE schemaname='public' ORDER BY tablename", String.class)) {
            rows.put(table, jdbc.queryForList("SELECT row_to_json(t)::text FROM " + quote(table)
                    + " t ORDER BY row_to_json(t)::text", String.class));
        }
        return rows;
    }

    private void command(String database, String user, String secret, String input, String tool, String... arguments) throws Exception {
        String bin = System.getenv("MYCHART_PG_BIN");
        List<String> command = new ArrayList<>();
        command.add(bin == null ? tool : Path.of(bin, tool + (System.getProperty("os.name").startsWith("Windows") ? ".exe" : "")).toString());
        command.addAll(List.of("--host=" + server.getHost(), "--port=" + (server.getPort() < 0 ? 5432 : server.getPort()),
                "--username=" + user, "--dbname=" + database));
        command.addAll(List.of(arguments));
        Path output = temporary.resolve(tool + "-" + UUID.randomUUID() + ".log");
        ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(output.toFile());
        builder.environment().put("PGPASSWORD", secret);
        Process process = builder.start();
        try (var stdin = process.getOutputStream()) {
            if (input != null) stdin.write(input.getBytes(StandardCharsets.UTF_8));
        }
        if (!process.waitFor(60, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            fail(tool + " exceeded the 60-second test timeout");
        }
        assertEquals(0, process.exitValue(), () -> tool + " failed: " + readOutput(output));
    }

    private static String readOutput(Path path) {
        try {
            return Files.readString(path);
        } catch (java.io.IOException error) {
            throw new java.io.UncheckedIOException(error);
        }
    }

    private JdbcTemplate admin() {
        return new JdbcTemplate(new DriverManagerDataSource(adminUrl, System.getenv("MYCHART_RECOVERY_DB_USER"),
                System.getenv("MYCHART_RECOVERY_DB_PASSWORD")));
    }

    private SecretBox secretBox(Path key) throws Exception {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("staging");
        return new SecretBox(Base64.getEncoder().encodeToString(Files.readAllBytes(key)), environment);
    }

    private JdbcTemplate jdbc(String database, String user) { return jdbc(database, user, password); }
    private JdbcTemplate jdbc(String database, String user, String secret) {
        return new JdbcTemplate(new DriverManagerDataSource(url(database), user, secret));
    }
    private String url(String database) { return "jdbc:postgresql://" + server.getRawAuthority() + "/" + database; }
    private static String quote(String identifier) { return "\"" + identifier.replace("\"", "\"\"") + "\""; }
}
