package com.MyChart.config;

import liquibase.changelog.ChangeLogParameters;
import liquibase.database.Database;
import liquibase.database.core.MySQLDatabase;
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
    void accountMigrationUsesTheCorrectIdTypeForBothDatabaseEngines() throws Exception {
        assertAccountSql(new MySQLDatabase(), "mysql", "BINARY(16)");
        assertAccountSql(new PostgresDatabase(), "postgresql", "UUID");
    }

    @Test
    void onboardingMigrationDefinesUniqueAccountLinksAndReviewAuditForBothEngines() throws Exception {
        assertOnboardingSql(new MySQLDatabase(), "mysql", "BINARY(16)", "DATETIME(6)");
        assertOnboardingSql(new PostgresDatabase(), "postgresql", "UUID", "TIMESTAMP WITH TIME ZONE");
    }

    private void assertOnboardingSql(Database database, String platform, String idType, String instantType)
            throws Exception {
        try (var resources = new ClassLoaderResourceAccessor()) {
            String path = "db/changelog/db.changelog-" + platform + ".yaml";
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
            String path = "db/changelog/db.changelog-" + platform + ".yaml";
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
