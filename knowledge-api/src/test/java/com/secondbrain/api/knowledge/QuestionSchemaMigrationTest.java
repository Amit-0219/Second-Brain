package com.secondbrain.api.knowledge;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class QuestionSchemaMigrationTest {

    @Test
    void preservesDecisionsAndEnforcesClassificationAndOptionScope() {
        try (var postgres = new PostgreSQLContainer("postgres:16")) {
            postgres.start();
            var db = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            var jdbc = new JdbcTemplate(db);
            Flyway.configure().dataSource(db).target("6").load().migrate();

            UUID item = UUID.randomUUID();
            UUID version = UUID.randomUUID();
            UUID option = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO knowledge_item (id, type, status, created_at)
                    VALUES (?, 'DECISION', 'ACTIVE', now())
                    """, item);
            insertVersion(jdbc, item, version, 1);
            jdbc.update("INSERT INTO decision_version VALUES (?, 'Where?', 'Paris', 'Nearby')", version);
            jdbc.update("""
                    INSERT INTO decision_version_options (id, knowledge_version_id, name, rejection_reason)
                    VALUES (?, ?, 'Rome', 'Distance'), (gen_random_uuid(), ?, 'Paris', NULL)
                    """, option, version, version);

            var migration = Flyway.configure().dataSource(db).target("7").load();
            UUID duplicate = UUID.randomUUID();
            jdbc.update("INSERT INTO decision_version_options (id, knowledge_version_id, name) VALUES (?, ?, 'Rome')",
                    duplicate, version);
            assertThrows(FlywayException.class, migration::migrate);
            assertEquals(3, jdbc.queryForObject("SELECT count(*) FROM decision_version_options", Integer.class));
            jdbc.update("DELETE FROM decision_version_options WHERE id = ?", duplicate);
            migration.migrate();

            assertEquals(1, jdbc.queryForObject("""
                    SELECT count(*) FROM knowledge_item i
                    JOIN knowledge_version v ON v.knowledge_item_id = i.id
                    JOIN question_version q ON q.knowledge_version_id = v.id
                    JOIN question_version_options o ON o.knowledge_version_id = q.knowledge_version_id
                    WHERE i.id = ? AND i.type = 'QUESTION_ANSWER' AND i.classification = 'DECISION'
                      AND i.status = 'ACTIVE' AND v.id = ? AND v.content_hash = 'original'
                      AND q.question = 'Where?' AND q.answer = 'Paris' AND q.rationale = 'Nearby'
                      AND o.id = ? AND o.name = 'Rome' AND o.rejection_reason = 'Distance'
                    """, Integer.class, item, version, option));

            UUID next = UUID.randomUUID();
            insertVersion(jdbc, item, next, 2);
            jdbc.update("INSERT INTO question_version (knowledge_version_id, question) VALUES (?, 'Where?')", next);
            String addOption = """
                    INSERT INTO question_version_options (id, knowledge_version_id, name)
                    VALUES (gen_random_uuid(), ?, 'Rome')
                    """;
            jdbc.update(addOption, next);
            assertThrows(DuplicateKeyException.class, () -> jdbc.update(addOption, next));
            assertThrows(DataIntegrityViolationException.class,
                    () -> jdbc.update("UPDATE knowledge_item SET type = 'FACT' WHERE id = ?", item));
            assertThrows(DataIntegrityViolationException.class,
                    () -> jdbc.update("UPDATE knowledge_item SET classification = 'pizza' WHERE id = ?", item));
            jdbc.update("""
                    INSERT INTO knowledge_item (id, type, classification, status, created_at)
                    VALUES (gen_random_uuid(), 'NOTE', 'PREFERENCE', 'ACTIVE', now()),
                           (gen_random_uuid(), 'DOCUMENT', 'FACT', 'ACTIVE', now())
                    """);
            jdbc.update("DELETE FROM knowledge_item WHERE id = ?", item);
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM question_version_options", Integer.class));
        }
    }

    private void insertVersion(JdbcTemplate jdbc, UUID item, UUID version, int number) {
        jdbc.update("""
                INSERT INTO knowledge_version (id, knowledge_item_id, version_number, content_hash, created_at)
                VALUES (?, ?, ?, 'original', now())
                """, version, item, number);
    }
}
