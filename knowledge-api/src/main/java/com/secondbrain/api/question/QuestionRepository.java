package com.secondbrain.api.question;

import com.secondbrain.api.knowledge.hashing.ContentHashes.QuestionOption;
import com.secondbrain.api.question.dto.QuestionResponse;
import com.secondbrain.api.question.dto.QuestionVersionSummary;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.jooq.Table;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static com.secondbrain.api.jooq.Tables.AUDIT_LOG;
import static com.secondbrain.api.jooq.Tables.KNOWLEDGE_ITEM;
import static com.secondbrain.api.jooq.Tables.KNOWLEDGE_VERSION;
import static com.secondbrain.api.jooq.Tables.OUTBOX_EVENT;
import static com.secondbrain.api.jooq.Tables.QUESTION_VERSION;
import static com.secondbrain.api.jooq.Tables.QUESTION_VERSION_OPTIONS;
import static org.jooq.Records.mapping;
import static org.jooq.impl.DSL.noCondition;
import static org.jooq.impl.DSL.when;

@Repository
public class QuestionRepository {

    record Snapshot(UUID versionId, int version, String contentHash, Instant createdAt, Instant versionCreatedAt,
                    String question, String answer, String rationale) {}

    private static final Table<?> QUESTION_HISTORY = KNOWLEDGE_ITEM
            .join(KNOWLEDGE_VERSION).on(KNOWLEDGE_VERSION.KNOWLEDGE_ITEM_ID.eq(KNOWLEDGE_ITEM.ID))
            .join(QUESTION_VERSION).on(QUESTION_VERSION.KNOWLEDGE_VERSION_ID.eq(KNOWLEDGE_VERSION.ID));

    private final DSLContext dsl;
    private final JsonMapper json;

    public QuestionRepository(DSLContext dsl, JsonMapper json) {
        this.dsl = dsl;
        this.json = json;
    }

    private static Condition questionWithId(UUID id) {
        return KNOWLEDGE_ITEM.ID.eq(id).and(KNOWLEDGE_ITEM.TYPE.eq("QUESTION_ANSWER"));
    }

    public void insertItem(UUID id, Instant createdAt) {
        dsl.insertInto(KNOWLEDGE_ITEM)
                .set(KNOWLEDGE_ITEM.ID, id)
                .set(KNOWLEDGE_ITEM.TYPE, "QUESTION_ANSWER")
                .set(KNOWLEDGE_ITEM.STATUS, "ACTIVE")
                .set(KNOWLEDGE_ITEM.CREATED_AT, createdAt.atOffset(ZoneOffset.UTC))
                .execute();
    }

    public boolean lockItem(UUID id) {
        return dsl.select(KNOWLEDGE_ITEM.ID)
                .from(KNOWLEDGE_ITEM)
                .where(questionWithId(id))
                .forUpdate()
                .fetchOptional().isPresent();
    }

    public Optional<Snapshot> find(UUID id, Integer version) {
        return dsl.select(KNOWLEDGE_VERSION.ID, KNOWLEDGE_VERSION.VERSION_NUMBER, KNOWLEDGE_VERSION.CONTENT_HASH,
                        KNOWLEDGE_ITEM.CREATED_AT.convertFrom(OffsetDateTime::toInstant),
                        KNOWLEDGE_VERSION.CREATED_AT.convertFrom(OffsetDateTime::toInstant),
                        QUESTION_VERSION.QUESTION, QUESTION_VERSION.ANSWER, QUESTION_VERSION.RATIONALE)
                .from(QUESTION_HISTORY)
                .where(questionWithId(id))
                .and(version == null ? noCondition() : KNOWLEDGE_VERSION.VERSION_NUMBER.eq(version))
                .orderBy(KNOWLEDGE_VERSION.VERSION_NUMBER.desc())
                .limit(1)
                .fetchOptional(mapping(Snapshot::new));
    }

    public List<QuestionOption> options(UUID versionId) {
        return dsl.select(QUESTION_VERSION_OPTIONS.NAME, QUESTION_VERSION_OPTIONS.ADVANTAGES,
                        QUESTION_VERSION_OPTIONS.DISADVANTAGES, QUESTION_VERSION_OPTIONS.REJECTION_REASON)
                .from(QUESTION_VERSION_OPTIONS)
                .where(QUESTION_VERSION_OPTIONS.KNOWLEDGE_VERSION_ID.eq(versionId))
                .fetch(mapping(QuestionOption::new))
                .stream().sorted(Comparator.comparing(QuestionOption::optionText)).toList();
    }

    public List<QuestionVersionSummary> history(UUID id) {
        return dsl.select(KNOWLEDGE_VERSION.VERSION_NUMBER, QUESTION_VERSION.QUESTION,
                        when(QUESTION_VERSION.ANSWER.isNotNull(), "COMPLETED").otherwise("PENDING"),
                        KNOWLEDGE_VERSION.CREATED_AT.convertFrom(OffsetDateTime::toInstant))
                .from(QUESTION_HISTORY)
                .where(questionWithId(id))
                .orderBy(KNOWLEDGE_VERSION.VERSION_NUMBER.desc())
                .fetch(mapping(QuestionVersionSummary::new));
    }

    public boolean append(QuestionResponse question, String contentHash) {
        UUID versionId = UUID.randomUUID();
        int inserted = dsl.insertInto(KNOWLEDGE_VERSION)
                .set(KNOWLEDGE_VERSION.ID, versionId)
                .set(KNOWLEDGE_VERSION.KNOWLEDGE_ITEM_ID, question.id())
                .set(KNOWLEDGE_VERSION.VERSION_NUMBER, question.version())
                .set(KNOWLEDGE_VERSION.CONTENT_HASH, contentHash)
                .set(KNOWLEDGE_VERSION.CREATED_AT, question.versionCreatedAt().atOffset(ZoneOffset.UTC))
                .onConflict(KNOWLEDGE_VERSION.KNOWLEDGE_ITEM_ID, KNOWLEDGE_VERSION.VERSION_NUMBER)
                .doNothing()
                .execute();
        if (inserted == 0) {
            return false;
        }
        dsl.insertInto(QUESTION_VERSION)
                .set(QUESTION_VERSION.KNOWLEDGE_VERSION_ID, versionId)
                .set(QUESTION_VERSION.QUESTION, question.question())
                .set(QUESTION_VERSION.ANSWER, question.answer())
                .set(QUESTION_VERSION.RATIONALE, question.rationale())
                .execute();
        for (var option : question.options()) {
            dsl.insertInto(QUESTION_VERSION_OPTIONS)
                    .set(QUESTION_VERSION_OPTIONS.ID, UUID.randomUUID())
                    .set(QUESTION_VERSION_OPTIONS.KNOWLEDGE_VERSION_ID, versionId)
                    .set(QUESTION_VERSION_OPTIONS.NAME, option.optionText())
                    .set(QUESTION_VERSION_OPTIONS.ADVANTAGES, option.advantages())
                    .set(QUESTION_VERSION_OPTIONS.DISADVANTAGES, option.disadvantages())
                    .set(QUESTION_VERSION_OPTIONS.REJECTION_REASON, option.rejectionReason())
                    .execute();
        }
        return true;
    }

    public void recordChange(QuestionResponse before, QuestionResponse after, String eventType, Instant now) {
        dsl.insertInto(AUDIT_LOG)
                .set(AUDIT_LOG.ID, UUID.randomUUID())
                .set(AUDIT_LOG.ENTITY_TYPE, "QUESTION_ANSWER")
                .set(AUDIT_LOG.ENTITY_ID, after.id())
                .set(AUDIT_LOG.ACTION, before == null ? "CREATE" : "UPDATE")
                .set(AUDIT_LOG.BEFORE_STATE, before == null ? null : jsonb(before))
                .set(AUDIT_LOG.AFTER_STATE, jsonb(after))
                .set(AUDIT_LOG.CREATED_AT, now.atOffset(ZoneOffset.UTC))
                .execute();
        var event = new QuestionEvent(UUID.randomUUID(), eventType, after.id(), after.version(), now);
        dsl.insertInto(OUTBOX_EVENT)
                .set(OUTBOX_EVENT.ID, event.eventId())
                .set(OUTBOX_EVENT.EVENT_TYPE, eventType)
                .set(OUTBOX_EVENT.PAYLOAD, jsonb(event))
                .set(OUTBOX_EVENT.STATUS, "PENDING")
                .set(OUTBOX_EVENT.CREATED_AT, now.atOffset(ZoneOffset.UTC))
                .execute();
    }

    private JSONB jsonb(Object value) {
        return JSONB.valueOf(json.writeValueAsString(value));
    }

    private record QuestionEvent(UUID eventId, String eventType, UUID knowledgeItemId, int version, Instant occurredAt) {}
}
