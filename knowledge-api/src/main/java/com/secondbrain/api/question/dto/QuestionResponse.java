package com.secondbrain.api.question.dto;

import com.secondbrain.api.knowledge.KnowledgeMetadataService.Classification;
import com.secondbrain.api.knowledge.hashing.ContentHashes.QuestionOption;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record QuestionResponse(
        UUID id,
        String question,
        String answer,
        String rationale,
        List<QuestionOption> options,
        Classification classification,
        List<String> tags,
        String status,
        int version,
        Instant createdAt,
        Instant versionCreatedAt
) {}
