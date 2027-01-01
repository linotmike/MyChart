package com.MyChart.sessions;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.session.config.SessionRepositoryCustomizer;
import org.springframework.session.jdbc.JdbcIndexedSessionRepository;

/**
 * Keeps an older request from undoing a newer one in the shared session store.
 *
 * <p>Every request writes its session's id, account name and last-access time back to the database, from the copy
 * it loaded when it began. A request that was still running when the person signed in (or finished two-step sign-in)
 * would write back the old session id and no account, silently signing them out right after they signed in; on slow
 * mobile connections overlapping requests are common. Here that write happens only if no newer request has written
 * the session since this one began (its last-access time is not older than the stored one). Attribute changes are
 * written separately and are not affected.
 *
 * <p>The query is standard SQL MERGE (PostgreSQL 15+ and H2). Its placeholders are bound in Spring Session's order:
 * session id, last access, max inactive interval, expiry, account name, primary key.
 */
@Configuration(proxyBeanMethods = false)
public class SessionStoreConfig {
    static final String UPDATE_UNLESS_NEWER = """
            MERGE INTO %TABLE_NAME% s
            USING (SELECT CAST(? AS CHAR(36)) AS SID, CAST(? AS BIGINT) AS LAST_ACCESS, CAST(? AS INT) AS MAX_INACTIVE,
                          CAST(? AS BIGINT) AS EXPIRY, CAST(? AS VARCHAR(100)) AS PRINCIPAL, CAST(? AS CHAR(36)) AS PK) p
            ON (s.PRIMARY_ID = p.PK)
            WHEN MATCHED AND s.LAST_ACCESS_TIME <= p.LAST_ACCESS THEN UPDATE SET
                SESSION_ID = p.SID, LAST_ACCESS_TIME = p.LAST_ACCESS, MAX_INACTIVE_INTERVAL = p.MAX_INACTIVE,
                EXPIRY_TIME = p.EXPIRY, PRINCIPAL_NAME = p.PRINCIPAL
            """;

    @Bean
    SessionRepositoryCustomizer<JdbcIndexedSessionRepository> olderRequestsDoNotUndoNewerOnes() {
        return repository -> repository.setUpdateSessionQuery(UPDATE_UNLESS_NEWER);
    }
}
