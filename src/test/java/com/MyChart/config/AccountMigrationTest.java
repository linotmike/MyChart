package com.MyChart.config;

import liquibase.changelog.ChangeLogParameters;
import liquibase.database.Database;
import liquibase.database.core.PostgresDatabase;
import liquibase.parser.ChangeLogParserFactory;
import liquibase.resource.ClassLoaderResourceAccessor;
import liquibase.sqlgenerator.SqlGeneratorFactory;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertTrue;

class AccountMigrationTest {

    @Test
    void accountMigrationUsesUuidIds() throws Exception {
        assertAccountSql(new PostgresDatabase(), "postgresql", "UUID");
    }

    @Test
    void onboardingMigrationDefinesUniqueAccountLinksAndReviewAudit() throws Exception {
        assertOnboardingSql(new PostgresDatabase(), "postgresql", "UUID", "TIMESTAMP WITH TIME ZONE");
    }

    @Test
    void dashboardMigrationPreservesAppointmentChangesAndReviewReferences() throws Exception {
        Database database = new PostgresDatabase();
        try (var resources = new ClassLoaderResourceAccessor()) {
            String path = "db/changelog/db.changelog-master.yaml";
            var changelog = ChangeLogParserFactory.getInstance().getParser(path, resources)
                    .parse(path, new ChangeLogParameters(database), resources);
            String sql = changelog.getChangeSets().stream()
                    .filter(changeSet -> changeSet.getFilePath().endsWith("db.changelog-doctor-dashboard.yaml"))
                    .flatMap(changeSet -> changeSet.getChanges().stream())
                    .flatMap(change -> Arrays.stream(change.generateStatements(database)))
                    .flatMap(statement -> Arrays.stream(SqlGeneratorFactory.getInstance().generateSql(statement, database)))
                    .map(statement -> statement.toSql().toUpperCase()).collect(Collectors.joining("\n"));
            assertTrue(sql.contains("LAST_CHANGED_AT TIMESTAMP WITH TIME ZONE"), sql);
            assertTrue(sql.contains("DOCTOR_REVIEW_ITEMS"), sql);
            assertTrue(sql.contains("PATIENT_ID UUID"), sql);
            assertTrue(sql.contains("FK_DOCTOR_REVIEW_APPOINTMENT"), sql);
            assertTrue(sql.contains("FK_DOCTOR_REVIEW_REVIEWER"), sql);
        }
    }

    @Test
    void clinicalMigrationPreservesLegacyPatientsAndConstrainsAccountLinksAndStaffMemberships() throws Exception {
        assertClinicalSql(new PostgresDatabase(), "postgresql", "UUID", "TIMESTAMP WITH TIME ZONE");
    }

    private void assertClinicalSql(Database database, String platform, String idType, String instantType)
            throws Exception {
        try (var resources = new ClassLoaderResourceAccessor()) {
            String path = "db/changelog/db.changelog-master.yaml";
            var changelog = ChangeLogParserFactory.getInstance().getParser(path, resources)
                    .parse(path, new ChangeLogParameters(database), resources);
            String sql = changelog.getChangeSets().stream()
                    .filter(changeSet -> changeSet.getId().startsWith("10-")
                            || changeSet.getId().startsWith("11-") || changeSet.getId().startsWith("12-"))
                    .flatMap(changeSet -> changeSet.getChanges().stream())
                    .flatMap(change -> Arrays.stream(change.generateStatements(database)))
                    .flatMap(statement -> Arrays.stream(SqlGeneratorFactory.getInstance().generateSql(statement, database)))
                    .map(statement -> statement.toSql().toUpperCase())
                    .collect(Collectors.joining("\n"));
            assertTrue(sql.contains("OWNER_PROVIDER_ID " + idType), sql);
            org.junit.jupiter.api.Assertions.assertFalse(sql.contains("OWNER_PROVIDER_ID " + idType + " NOT NULL"), sql);
            assertTrue(sql.contains("UK_PATIENTS_ACCOUNT"), sql);
            assertTrue(sql.contains("FK_STAFF_ASSIGNMENTS_MEMBERSHIP"), sql);
            assertTrue(sql.contains("UK_STAFF_ASSIGNMENT"), sql);
            assertTrue(sql.contains("UK_PATIENT_PROVIDER_GRANT"), sql);
            assertTrue(sql.contains("UK_INVITATIONS_TOKEN"), sql);
            assertTrue(sql.contains("EXPIRES_AT " + instantType), sql);
        }
    }

    private void assertOnboardingSql(Database database, String platform, String idType, String instantType)
            throws Exception {
        try (var resources = new ClassLoaderResourceAccessor()) {
            String path = "db/changelog/db.changelog-master.yaml";
            var changelog = ChangeLogParserFactory.getInstance().getParser(path, resources)
                    .parse(path, new ChangeLogParameters(database), resources);
            String sql = changelog.getChangeSets().stream()
                    .filter(changeSet -> changeSet.getId().equals("8-provider-account-link")
                            || changeSet.getId().equals("9-create-provider-applications"))
                    .flatMap(changeSet -> changeSet.getChanges().stream())
                    .flatMap(change -> Arrays.stream(change.generateStatements(database)))
                    .flatMap(statement -> Arrays.stream(
                            SqlGeneratorFactory.getInstance().generateSql(statement, database)))
                    .map(statement -> statement.toSql().toUpperCase())
                    .collect(Collectors.joining("\n"));
            assertTrue(sql.contains("ACCOUNT_ID " + idType), sql);
            assertTrue(sql.contains("REVIEWED_AT " + instantType), sql);
            assertTrue(sql.contains("FK_PROVIDERS_ACCOUNT"), sql);
            assertTrue(sql.contains("UK_PROVIDERS_ACCOUNT"), sql);
            assertTrue(sql.contains("FK_PROVIDER_APPLICATIONS_REVIEWER"), sql);
            assertTrue(sql.contains("UK_PROVIDER_APPLICATIONS_ACCOUNT"), sql);
        }
    }

    private void assertAccountSql(Database database, String platform, String idType) throws Exception {
        try (var resources = new ClassLoaderResourceAccessor()) {
            String path = "db/changelog/db.changelog-master.yaml";
            var changelog = ChangeLogParserFactory.getInstance().getParser(path, resources)
                    .parse(path, new ChangeLogParameters(database), resources);
            var change = changelog.getChangeSets().stream()
                    .filter(changeSet -> changeSet.getId().equals("7-create-accounts"))
                    .findFirst().orElseThrow().getChanges().get(0);
            String sql = Arrays.stream(change.generateStatements(database))
                    .flatMap(statement -> Arrays.stream(
                            SqlGeneratorFactory.getInstance().generateSql(statement, database)))
                    .map(statement -> statement.toSql().toUpperCase())
                    .collect(Collectors.joining("\n"));
            assertTrue(sql.contains("ID " + idType), sql);
            assertTrue(sql.contains("PASSWORD_HASH VARCHAR(255)"), sql);
            assertTrue(sql.contains("UNIQUE"), sql);
        }
    }
}
