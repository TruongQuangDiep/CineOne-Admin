package com.example.cineone_admin.sync;

import com.example.cineone_admin.entity.DataProvider;
import jakarta.persistence.EntityManager;

import java.time.LocalDate;
import java.util.*;

import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.*;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.*;

@DataJpaTest(
        properties = {
                "spring.jpa.hibernate.ddl-auto=create-drop",
                "spring.datasource.url=jdbc:h2:mem:cloudrecover;MODE=MySQL;DB_CLOSE_DELAY=-1",
                "spring.datasource.driver-class-name=org.h2.Driver",
                "spring.datasource.username=sa",
                "spring.datasource.password=",
                "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect"
        },
        showSql = false
)
@Import(SyncLogService.class)
@AutoConfigureTestDatabase(
        replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class CloudSyncRecoveryTests {

    @Autowired SyncLogService logs;
    @Autowired EntityManager em;
    @Autowired PlatformTransactionManager manager;

    Long id;

    @BeforeEach
    void prepare() {
        var tx = new TransactionTemplate(manager);

        id = tx.execute(s -> {
            em.createQuery(
                    "delete from ProviderSyncLog")
                    .executeUpdate();

            var provider = new DataProvider();

            provider.setCode("TEST_" + UUID.randomUUID());
            provider.setName("Test");
            provider.setProviderType("TEST");

            em.persist(provider);
            return provider.getProviderId();
        });
    }

    @Test
    void preparedJobRecoversAndOldGenerationCannotClaim() {
        var first = logs.reserve(
                id, "auto:2026-12-12:1");

        logs.failAllUnfinishedOnStartup();

        var retry = logs.reserve(
                id, "auto:2026-12-12:1");

        assertTrue(retry.created());
        assertEquals(first.id(), retry.id());
        assertEquals(2, retry.attempt());

        assertFalse(logs.claim(
                first.id(), first.attempt()));

        assertTrue(logs.claim(
                retry.id(), retry.attempt()));
    }

    @Test
    void runningJobIsNotAutomaticallyRerunAfterRestart() {
        var job = logs.reserve(
                id, "auto:2026-12-12:1");

        assertTrue(logs.claim(
                job.id(), job.attempt()));

        logs.failAllUnfinishedOnStartup();

        assertEquals(
                "INTERRUPTED",
                logs.state(job.id()).get("phase"));

        assertFalse(logs.reserve(
                id, "auto:2026-12-12:1").created());
    }

    @Test
    void preparedRetryHasThreeAttemptLimit() {
        for (int n = 1; n <= 3; n++) {
            var job = logs.reserve(
                    id, "auto:2026-12-12:1");

            assertTrue(job.created());

            logs.preparationFailed(
                    job.id(), job.attempt());
        }

        var ended = logs.reserve(
                id, "auto:2026-12-12:1");

        assertFalse(ended.created());

        assertEquals(
                "EXHAUSTED",
                logs.state(ended.id()).get("phase"));
    }

    @Test
    void globalAdmissionRejectsAnotherJob() {
        Long other = new TransactionTemplate(manager)
                .execute(s -> {
                    var p = new DataProvider();

                    p.setCode("OTHER_" + UUID.randomUUID());
                    p.setName("Other");
                    p.setProviderType("TEST");

                    em.persist(p);
                    return p.getProviderId();
                });

        logs.reserve(id, "auto:2026-12-12:1");

        assertThrows(
                SyncAlreadyRunningException.class,
                () -> logs.reserve(
                        other, "auto:2026-12-12:2"));
    }

    @Test
    void finishedLogRetainsRequestKey() {
        var job = logs.reserve(
                id, "auto:2026-12-12:1");

        assertTrue(logs.claim(
                job.id(), job.attempt()));

        logs.finish(new SyncRunResult(
                job.id(),
                "TEST",
                "SUCCESS",
                LocalDate.now(),
                1,
                1,
                0,
                1,
                List.of()));

        var retry = logs.reserve(
                id, "auto:2026-12-12:1");

        assertFalse(retry.created());
        assertEquals(job.id(), retry.id());
    }
}
