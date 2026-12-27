package com.secondbrain.api.note.dto;

import com.secondbrain.api.knowledge.KnowledgeMetadataService.Classification;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record GetNoteResponse(
        UUID id,
        String title,
        String content,
        int version,
        Instant createdAt,
        Classification classification,
        List<String> tags
) {
    public GetNoteResponse {
        tags = tags == null ? List.of() : tags;
    }

    public GetNoteResponse(UUID id, String title, String content, int version, Instant createdAt) {
        this(id, title, content, version, createdAt, null, List.of());
    }
}
