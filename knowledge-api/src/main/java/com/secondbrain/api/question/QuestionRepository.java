package com.secondbrain.api.question;

import com.secondbrain.api.knowledge.hashing.ContentHashes.QuestionOption;
import com.secondbrain.api.question.dto.QuestionResponse;
import com.secondbrain.api.question.dto.QuestionVersionSummary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class QuestionRepository {

    record Snapshot(UUID versionId, int version, String contentHash, Instant createdAt, Instant versionCreatedAt,
                    String question, String answer, String rationale) {}

    private final JdbcTemplate jdbc;
    private final JsonMapper json;

    public QuestionRepository(JdbcTemplate jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public void insertItem(UUID id, Instant createdAt) {
        jdbc.update("""
                INSERT INTO knowledge_item (id, type, status, created_at)
                VALUES (?, 'QUESTION_ANSWER', 'ACTIVE', ?)
                """, id, Timestamp.from(createdAt));
    }

    public boolean lockItem(UUID id) {
        return !jdbc.queryForList("""
                SELECT id FROM knowledge_item WHERE id = ? AND type = 'QUESTION_ANSWER' FOR UPDATE
                """, UUID.class, id).isEmpty();
    }

    public Optional<Snapshot> find(UUID id, Integer version) {
        return jdbc.query("""
                SELECT v.id, v.version_number, v.content_hash, i.created_at, v.created_at AS version_created_at,
                       q.question, q.answer, q.rationale
                FROM knowledge_item i
                JOIN knowledge_version v ON v.knowledge_item_id = i.id
                JOIN question_version q ON q.knowledge_version_id = v.id
                WHERE i.id = ? AND i.type = 'QUESTION_ANSWER'
                  AND (CAST(? AS int) IS NULL OR v.version_number = ?)
                ORDER BY v.version_number DESC LIMIT 1
                """, (rs, row) -> new Snapshot(rs.getObject("id", UUID.class), rs.getInt("version_number"),
                rs.getString("content_hash"), rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("version_created_at").toInstant(), rs.getString("question"),
                rs.getString("answer"), rs.getString("rationale")), id, version, version).stream().findFirst();
    }

    public List<QuestionOption> options(UUID versionId) {
        return jdbc.query("""
                SELECT name, advantages, disadvantages, rejection_reason FROM question_version_options
                WHERE knowledge_version_id = ?
                """, (rs, row) -> new QuestionOption(rs.getString("name"), rs.getString("advantages"),
                rs.getString("disadvantages"), rs.getString("rejection_reason")), versionId)
                .stream().sorted(java.util.Comparator.comparing(QuestionOption::optionText)).toList();
    }

    public List<QuestionVersionSummary> history(UUID id) {
        return jdbc.query("""
                SELECT v.version_number, q.question, q.answer IS NOT NULL AS answered, v.created_at
                FROM knowledge_item i
                JOIN knowledge_version v ON v.knowledge_item_id = i.id
                JOIN question_version q ON q.knowledge_version_id = v.id
                WHERE i.id = ? AND i.type = 'QUESTION_ANSWER'
                ORDER BY v.version_number DESC
                """, (rs, row) -> new QuestionVersionSummary(rs.getInt("version_number"), rs.getString("question"),
                rs.getBoolean("answered") ? "COMPLETED" : "PENDING", rs.getTimestamp("created_at").toInstant()), id);
    }

    public boolean append(QuestionResponse question, String contentHash) {
        UUID versionId = UUID.randomUUID();
        int count = jdbc.update("""
                INSERT INTO knowledge_version (id, knowledge_item_id, version_number, content_hash, created_at)
                VALUES (?, ?, ?, ?, ?) ON CONFLICT (knowledge_item_id, version_number) DO NOTHING
                """, versionId, question.id(), question.version(), contentHash, Timestamp.from(question.versionCreatedAt()));
        if (count == 0) {
            return false;
        }
        jdbc.update("""
                INSERT INTO question_version (knowledge_version_id, question, answer, rationale)
                VALUES (?, ?, ?, ?)
                """, versionId, question.question(), question.answer(), question.rationale());
        for (var option : question.options()) {
            jdbc.update("""
                    INSERT INTO question_version_options
                        (id, knowledge_version_id, name, advantages, disadvantages, rejection_reason)
                    VALUES (?, ?, ?, ?, ?, ?)
                    """, UUID.randomUUID(), versionId, option.optionText(), option.advantages(),
                    option.disadvantages(), option.rejectionReason());
        }
        return true;
    }

    public void recordChange(QuestionResponse before, QuestionResponse after, String eventType, Instant now) {
        jdbc.update("""
                INSERT INTO audit_log (id, entity_type, entity_id, action, before_state, after_state, created_at)
                VALUES (?, 'QUESTION_ANSWER', ?, ?, CAST(? AS jsonb), CAST(? AS jsonb), ?)
                """, UUID.randomUUID(), after.id(), before == null ? "CREATE" : "UPDATE",
                before == null ? null : json.writeValueAsString(before), json.writeValueAsString(after),
                Timestamp.from(now));
        var event = new QuestionEvent(UUID.randomUUID(), eventType, after.id(), after.version(), now);
        jdbc.update("""
                INSERT INTO outbox_event (id, event_type, payload, status, created_at)
                VALUES (?, ?, CAST(? AS jsonb), 'PENDING', ?)
                """, event.eventId(), eventType, json.writeValueAsString(event), Timestamp.from(now));
    }

    private record QuestionEvent(UUID eventId, String eventType, UUID knowledgeItemId, int version, Instant occurredAt) {}
}
