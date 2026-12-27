package com.secondbrain.api.note.dto;

import com.secondbrain.api.knowledge.KnowledgeMetadataService.Classification;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;

import java.util.List;

public record UpdateNoteRequest(
        @NotBlank String title,
        @NotBlank String content,
        @Positive int expectedVersion,
        Classification classification,
        List<@NotBlank String> tags
) {
    public UpdateNoteRequest {
        tags = tags == null ? List.of() : tags;
    }

    public UpdateNoteRequest(String title, String content, int expectedVersion) {
        this(title, content, expectedVersion, null, List.of());
    }
}
