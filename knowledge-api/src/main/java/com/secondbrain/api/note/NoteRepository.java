package com.secondbrain.api.note;

import com.secondbrain.api.note.dto.NoteWriteResponse;
import com.secondbrain.api.note.dto.GetNoteResponse;
import com.secondbrain.api.note.dto.NoteVersionSummary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class NoteRepository {

    private static final RowMapper<GetNoteResponse> NOTE_MAPPER = (rs, rowNum) -> new GetNoteResponse(
            rs.getObject("id", UUID.class),
            rs.getString("title"),
            rs.getString("content"),
            rs.getInt("version_number"),
            rs.getTimestamp("created_at").toInstant()
    );

    private final JdbcTemplate jdbc;
    private final JsonMapper json;

    public NoteRepository(JdbcTemplate jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public Optional<GetNoteResponse> findLatest(UUID id) {
        return jdbc.query("""
                SELECT i.id, m.title, v.content, v.version_number, i.created_at
                FROM knowledge_item i
                JOIN knowledge_version v ON v.knowledge_item_id = i.id
                JOIN note_version_metadata m ON m.knowledge_version_id = v.id
                WHERE i.id = ? AND i.type = 'NOTE'
                ORDER BY v.version_number DESC
                LIMIT 1
                """, NOTE_MAPPER, id).stream().findFirst();
    }

    public List<NoteVersionSummary> findVersions(UUID id) {
        return jdbc.query("""
                SELECT v.version_number, m.title, v.created_at
                FROM knowledge_item i
                JOIN knowledge_version v ON v.knowledge_item_id = i.id
                JOIN note_version_metadata m ON m.knowledge_version_id = v.id
                WHERE i.id = ? AND i.type = 'NOTE'
                ORDER BY v.version_number DESC
                """, (rs, rowNum) -> new NoteVersionSummary(
                        rs.getInt("version_number"),
                        rs.getString("title"),
                        rs.getTimestamp("created_at").toInstant()
                ), id);
    }

    public Optional<GetNoteResponse> findVersion(UUID id, int version) {
        return jdbc.query("""
                SELECT i.id, m.title, v.content, v.version_number, v.created_at
                FROM knowledge_item i
                JOIN knowledge_version v ON v.knowledge_item_id = i.id
                JOIN note_version_metadata m ON m.knowledge_version_id = v.id
                WHERE i.id = ? AND i.type = 'NOTE' AND v.version_number = ?
                """, NOTE_MAPPER, id, version).stream().findFirst();
    }

    public void insertItem(NoteWriteResponse note) {
        jdbc.update("""
                INSERT INTO knowledge_item (id, type, status, created_at)
                VALUES (?, 'NOTE', 'ACTIVE', ?)
                """, note.id(), Timestamp.from(note.createdAt()));
    }

    public boolean appendVersion(NoteWriteResponse note, String content, String hash, Instant occurredAt) {
        UUID versionId = UUID.randomUUID();
        int inserted = jdbc.update("""
                INSERT INTO knowledge_version
                    (id, knowledge_item_id, version_number, content, content_hash, created_at)
                VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT (knowledge_item_id, version_number) DO NOTHING
                """, versionId, note.id(), note.version(), content, hash, Timestamp.from(occurredAt));
        if (inserted == 0) {
            return false;
        }
        jdbc.update("""
                INSERT INTO note_version_metadata (knowledge_version_id, title) VALUES (?, ?)
                """, versionId, note.title());
        return true;
    }

    public void audit(NoteWriteResponse before, NoteWriteResponse after, Instant occurredAt) {
        jdbc.update("""
                INSERT INTO audit_log (id, entity_type, entity_id, action, before_state, after_state, created_at)
                VALUES (?, 'NOTE', ?, ?, CAST(? AS jsonb), CAST(? AS jsonb), ?)
                """, UUID.randomUUID(), after.id(), before == null ? "CREATE" : "UPDATE",
                before == null ? null : json.writeValueAsString(before),
                json.writeValueAsString(after), Timestamp.from(occurredAt));
    }

    public void enqueue(String eventType, NoteWriteResponse note, Instant occurredAt) {
        var event = new NoteEvent(UUID.randomUUID(), eventType, note.id(), note.version(), occurredAt);
        jdbc.update("""
                INSERT INTO outbox_event (id, event_type, payload, status, created_at)
                VALUES (?, ?, CAST(? AS jsonb), 'PENDING', ?)
                """, event.eventId(), event.eventType(), json.writeValueAsString(event), Timestamp.from(occurredAt));
    }

    private record NoteEvent(UUID eventId, String eventType, UUID knowledgeItemId, int version, Instant occurredAt) {}
}
