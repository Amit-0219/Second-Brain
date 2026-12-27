package com.secondbrain.api.note.dto;

import com.secondbrain.api.knowledge.KnowledgeMetadataService.Classification;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record NoteWriteResponse(
        UUID id,
        String title,
        int version,
        Instant createdAt,
        Classification classification,
        List<String> tags
) {
    public NoteWriteResponse {
        tags = tags == null ? List.of() : tags;
    }

    public NoteWriteResponse(UUID id, String title, int version, Instant createdAt) {
        this(id, title, version, createdAt, null, List.of());
    }
}
