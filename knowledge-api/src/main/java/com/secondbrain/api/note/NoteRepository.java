package com.secondbrain.api.note;

import com.secondbrain.api.note.dto.NoteVersionSummary;
import com.secondbrain.api.note.dto.NoteWriteResponse;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.jooq.Table;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static com.secondbrain.api.jooq.Tables.AUDIT_LOG;
import static com.secondbrain.api.jooq.Tables.KNOWLEDGE_ITEM;
import static com.secondbrain.api.jooq.Tables.KNOWLEDGE_VERSION;
import static com.secondbrain.api.jooq.Tables.NOTE_VERSION;
import static com.secondbrain.api.jooq.Tables.OUTBOX_EVENT;
import static org.jooq.Records.mapping;

@Repository
public class NoteRepository {

    private static final Table<?> NOTE_HISTORY = KNOWLEDGE_ITEM
            .join(KNOWLEDGE_VERSION).on(KNOWLEDGE_VERSION.KNOWLEDGE_ITEM_ID.eq(KNOWLEDGE_ITEM.ID))
            .join(NOTE_VERSION).on(NOTE_VERSION.KNOWLEDGE_VERSION_ID.eq(KNOWLEDGE_VERSION.ID));

    private final DSLContext dsl;
    private final JsonMapper json;

    public NoteRepository(DSLContext dsl, JsonMapper json) {
        this.dsl = dsl;
        this.json = json;
    }

    private static Condition noteWithId(UUID id) {
        return KNOWLEDGE_ITEM.ID.eq(id).and(KNOWLEDGE_ITEM.TYPE.eq("NOTE"));
    }

    record Snapshot(UUID id, String title, String content, int version, Instant createdAt) {}

    public boolean lockItem(UUID id) {
        return dsl.select(KNOWLEDGE_ITEM.ID)
                .from(KNOWLEDGE_ITEM)
                .where(noteWithId(id))
                .forUpdate()
                .fetchOptional().isPresent();
    }

    public Optional<Snapshot> findLatest(UUID id) {
        return dsl.select(KNOWLEDGE_ITEM.ID, NOTE_VERSION.TITLE, NOTE_VERSION.CONTENT,
                        KNOWLEDGE_VERSION.VERSION_NUMBER, KNOWLEDGE_ITEM.CREATED_AT.convertFrom(OffsetDateTime::toInstant))
                .from(NOTE_HISTORY)
                .where(noteWithId(id))
                .orderBy(KNOWLEDGE_VERSION.VERSION_NUMBER.desc())
                .limit(1)
                .fetchOptional(mapping(Snapshot::new));
    }

    public List<NoteVersionSummary> findVersions(UUID id) {
        return dsl.select(KNOWLEDGE_VERSION.VERSION_NUMBER, NOTE_VERSION.TITLE,
                        KNOWLEDGE_VERSION.CREATED_AT.convertFrom(OffsetDateTime::toInstant))
                .from(NOTE_HISTORY)
                .where(noteWithId(id))
                .orderBy(KNOWLEDGE_VERSION.VERSION_NUMBER.desc())
                .fetch(mapping(NoteVersionSummary::new));
    }

    public Optional<Snapshot> findVersion(UUID id, int version) {
        return dsl.select(KNOWLEDGE_ITEM.ID, NOTE_VERSION.TITLE, NOTE_VERSION.CONTENT,
                        KNOWLEDGE_VERSION.VERSION_NUMBER, KNOWLEDGE_VERSION.CREATED_AT.convertFrom(OffsetDateTime::toInstant))
                .from(NOTE_HISTORY)
                .where(noteWithId(id))
                .and(KNOWLEDGE_VERSION.VERSION_NUMBER.eq(version))
                .fetchOptional(mapping(Snapshot::new));
    }

    public void insertItem(NoteWriteResponse note) {
        dsl.insertInto(KNOWLEDGE_ITEM)
                .set(KNOWLEDGE_ITEM.ID, note.id())
                .set(KNOWLEDGE_ITEM.TYPE, "NOTE")
                .set(KNOWLEDGE_ITEM.STATUS, "ACTIVE")
                .set(KNOWLEDGE_ITEM.CREATED_AT, note.createdAt().atOffset(ZoneOffset.UTC))
                .execute();
    }

    public boolean appendVersion(NoteWriteResponse note, String content, String contentHash, Instant occurredAt) {
        UUID versionId = UUID.randomUUID();
        int inserted = dsl.insertInto(KNOWLEDGE_VERSION)
                .set(KNOWLEDGE_VERSION.ID, versionId)
                .set(KNOWLEDGE_VERSION.KNOWLEDGE_ITEM_ID, note.id())
                .set(KNOWLEDGE_VERSION.VERSION_NUMBER, note.version())
                .set(KNOWLEDGE_VERSION.CONTENT_HASH, contentHash)
                .set(KNOWLEDGE_VERSION.CREATED_AT, occurredAt.atOffset(ZoneOffset.UTC))
                .onConflict(KNOWLEDGE_VERSION.KNOWLEDGE_ITEM_ID, KNOWLEDGE_VERSION.VERSION_NUMBER)
                .doNothing()
                .execute();
        if (inserted == 0) {
            return false;
        }
        dsl.insertInto(NOTE_VERSION)
                .set(NOTE_VERSION.KNOWLEDGE_VERSION_ID, versionId)
                .set(NOTE_VERSION.TITLE, note.title())
                .set(NOTE_VERSION.CONTENT, content)
                .execute();
        return true;
    }

    public void audit(NoteWriteResponse before, NoteWriteResponse after, Instant occurredAt) {
        dsl.insertInto(AUDIT_LOG)
                .set(AUDIT_LOG.ID, UUID.randomUUID())
                .set(AUDIT_LOG.ENTITY_TYPE, "NOTE")
                .set(AUDIT_LOG.ENTITY_ID, after.id())
                .set(AUDIT_LOG.ACTION, before == null ? "CREATE" : "UPDATE")
                .set(AUDIT_LOG.BEFORE_STATE, before == null ? null : jsonb(before))
                .set(AUDIT_LOG.AFTER_STATE, jsonb(after))
                .set(AUDIT_LOG.CREATED_AT, occurredAt.atOffset(ZoneOffset.UTC))
                .execute();
    }

    public void enqueue(String eventType, NoteWriteResponse note, Instant occurredAt) {
        var event = new NoteEvent(UUID.randomUUID(), eventType, note.id(), note.version(), occurredAt);
        dsl.insertInto(OUTBOX_EVENT)
                .set(OUTBOX_EVENT.ID, event.eventId())
                .set(OUTBOX_EVENT.EVENT_TYPE, event.eventType())
                .set(OUTBOX_EVENT.PAYLOAD, jsonb(event))
                .set(OUTBOX_EVENT.STATUS, "PENDING")
                .set(OUTBOX_EVENT.CREATED_AT, occurredAt.atOffset(ZoneOffset.UTC))
                .execute();
    }

    private JSONB jsonb(Object value) {
        return JSONB.valueOf(json.writeValueAsString(value));
    }

    private record NoteEvent(UUID eventId, String eventType, UUID knowledgeItemId, int version, Instant occurredAt) {}
}
