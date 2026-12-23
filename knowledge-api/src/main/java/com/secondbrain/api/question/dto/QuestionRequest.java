package com.secondbrain.api.question.dto;

import com.secondbrain.api.knowledge.KnowledgeMetadataService.Classification;
import com.secondbrain.api.knowledge.hashing.ContentHashes.QuestionOption;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.util.List;

public record QuestionRequest(
        @NotBlank String question,
        String answer,
        String rationale,
        List<@NotNull QuestionOption> options,
        Classification classification,
        List<@NotBlank String> tags,
        @Positive Integer expectedVersion
) {
    public QuestionRequest {
        options = options == null ? List.of() : options;
        tags = tags == null ? List.of() : tags;
    }
}
