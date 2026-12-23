package com.secondbrain.api.knowledge;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
public class KnowledgeMetadataService {

    public enum Classification { FACT, PREFERENCE, DECISION }

    public record Metadata(Classification classification, List<String> tags) {
        public Metadata {
            tags = tags.stream().distinct().sorted().toList();
        }
    }

    private final JdbcTemplate jdbc;

    public KnowledgeMetadataService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Metadata read(UUID id) {
        var classification = jdbc.queryForObject(
                "SELECT classification FROM knowledge_item WHERE id = ?", String.class, id);
        var tags = jdbc.queryForList("""
                SELECT t.name FROM tag t JOIN knowledge_tag k ON k.tag_id = t.id
                WHERE k.knowledge_item_id = ?
                """, String.class, id);
        return new Metadata(classification == null ? null : Classification.valueOf(classification), tags);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void save(UUID id, Metadata metadata) {
        jdbc.update("UPDATE knowledge_item SET classification = ? WHERE id = ?",
                metadata.classification() == null ? null : metadata.classification().name(), id);
        jdbc.update("DELETE FROM knowledge_tag WHERE knowledge_item_id = ?", id);
        for (String tag : metadata.tags()) {
            jdbc.update("INSERT INTO tag (id, name) VALUES (?, ?) ON CONFLICT (name) DO NOTHING",
                    UUID.randomUUID(), tag);
            jdbc.update("INSERT INTO knowledge_tag (knowledge_item_id, tag_id) SELECT ?, id FROM tag WHERE name = ?",
                    id, tag);
        }
    }
}
