package com.secondbrain.api.note.dto;

import com.secondbrain.api.knowledge.KnowledgeMetadataService.Classification;
import jakarta.validation.constraints.NotBlank;

import java.util.List;

public record CreateNoteRequest(
        @NotBlank String title,
        @NotBlank String content,
        Classification classification,
        List<@NotBlank String> tags
) {
    public CreateNoteRequest {
        tags = tags == null ? List.of() : tags;
    }
}
