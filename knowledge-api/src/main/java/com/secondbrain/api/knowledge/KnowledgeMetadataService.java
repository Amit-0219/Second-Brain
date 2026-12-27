package com.secondbrain.api.knowledge;

import org.jooq.DSLContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

import static com.secondbrain.api.jooq.Tables.KNOWLEDGE_ITEM;
import static com.secondbrain.api.jooq.Tables.KNOWLEDGE_TAG;
import static com.secondbrain.api.jooq.Tables.TAG;
import static org.jooq.impl.DSL.val;

@Service
public class KnowledgeMetadataService {

    public enum Classification { FACT, PREFERENCE, DECISION }

    public record Metadata(Classification classification, List<String> tags) {
        public Metadata {
            tags = tags.stream().distinct().sorted().toList();
        }
    }

    private final DSLContext dsl;

    public KnowledgeMetadataService(DSLContext dsl) {
        this.dsl = dsl;
    }

    public Metadata read(UUID id) {
        var classification = dsl.select(KNOWLEDGE_ITEM.CLASSIFICATION)
                .from(KNOWLEDGE_ITEM)
                .where(KNOWLEDGE_ITEM.ID.eq(id))
                .fetchSingle().value1();
        var tags = dsl.select(TAG.NAME)
                .from(TAG)
                .join(KNOWLEDGE_TAG).on(KNOWLEDGE_TAG.TAG_ID.eq(TAG.ID))
                .where(KNOWLEDGE_TAG.KNOWLEDGE_ITEM_ID.eq(id))
                .fetch(TAG.NAME);
        return new Metadata(classification == null ? null : Classification.valueOf(classification), tags);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void save(UUID id, Metadata metadata) {
        dsl.update(KNOWLEDGE_ITEM)
                .set(KNOWLEDGE_ITEM.CLASSIFICATION,
                        metadata.classification() == null ? null : metadata.classification().name())
                .where(KNOWLEDGE_ITEM.ID.eq(id))
                .execute();
        dsl.deleteFrom(KNOWLEDGE_TAG)
                .where(KNOWLEDGE_TAG.KNOWLEDGE_ITEM_ID.eq(id))
                .execute();
        for (String tag : metadata.tags()) {
            dsl.insertInto(TAG)
                    .set(TAG.ID, UUID.randomUUID())
                    .set(TAG.NAME, tag)
                    .onConflict(TAG.NAME)
                    .doNothing()
                    .execute();
            dsl.insertInto(KNOWLEDGE_TAG, KNOWLEDGE_TAG.KNOWLEDGE_ITEM_ID, KNOWLEDGE_TAG.TAG_ID)
                    .select(dsl.select(val(id), TAG.ID).from(TAG).where(TAG.NAME.eq(tag)))
                    .execute();
        }
    }
}
