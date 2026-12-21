package com.secondbrain.api.note.dto;

import java.time.Instant;
import java.util.UUID;

public record GetNoteResponse(
        UUID id,
        String title,
        String content,
        int version,
        Instant createdAt
) {}
