package com.secondbrain.api.note.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;

public record UpdateNoteRequest(
        @NotBlank String title,
        @NotBlank String content,
        @Positive int expectedVersion
) {}
