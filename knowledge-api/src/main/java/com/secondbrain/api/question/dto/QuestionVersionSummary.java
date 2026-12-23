package com.secondbrain.api.question.dto;

import java.time.Instant;

public record QuestionVersionSummary(int version, String question, String status, Instant createdAt) {}
