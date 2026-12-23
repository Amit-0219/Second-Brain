package com.secondbrain.api.knowledge;

import com.secondbrain.api.knowledge.hashing.ContentHashes;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class VersionContentMigrationTest {

    @Test
    void protectsLegacyDocumentsAndUpgradesExistingNoteVersions() {
        try (var postgres = new PostgreSQLContainer("postgres:16")) {
            postgres.start();
            var db = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            var jdbc = new JdbcTemplate(db);
            Flyway.configure().dataSource(db).target("5").load().migrate();
            UUID note = UUID.randomUUID();
            UUID doc = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO knowledge_item (id, type, status, created_at)
                    VALUES (?, 'NOTE', 'ACTIVE', now()), (?, 'DOCUMENT', 'ACTIVE', now())
                    """, note, doc);
            jdbc.update("INSERT INTO document_metadata VALUES (?, 'a.txt', 'text/plain', '/tmp/a.txt')", doc);
            for (int version = 1; version <= 2; version++) {
                UUID id = UUID.randomUUID();
                jdbc.update("""
                        INSERT INTO knowledge_version
                            (id, knowledge_item_id, version_number, content, content_hash, created_at)
                        VALUES (?, ?, ?, ?, 'legacy', now())
                        """, id, note, version, "café\n" + version);
                jdbc.update("INSERT INTO note_version_metadata VALUES (?, ?)", id, "标题 " + version);
            }

            var flyway = Flyway.configure().dataSource(db).target("6").load();
            assertThrows(FlywayException.class, flyway::migrate);
            assertEquals("a.txt", jdbc.queryForObject("SELECT filename FROM document_metadata", String.class));
            jdbc.update("DELETE FROM knowledge_item WHERE id = ?", doc);
            flyway.migrate();

            var rows = jdbc.queryForList("""
                    SELECT n.title, n.content, v.content_hash
                    FROM knowledge_version v JOIN note_version n ON n.knowledge_version_id = v.id
                    WHERE v.knowledge_item_id = ? ORDER BY v.version_number
                    """, note);
            assertEquals(2, rows.size());
            for (int version = 1; version <= 2; version++) {
                var row = rows.get(version - 1);
                assertEquals("标题 " + version, row.get("title"));
                assertEquals("café\n" + version, row.get("content"));
                assertEquals(ContentHashes.note("标题 " + version, "café\n" + version), row.get("content_hash"));
            }
        }
    }
}
