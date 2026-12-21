package com.secondbrain.api.note.dto;

import java.time.Instant;
import java.util.UUID;

public record NoteWriteResponse(
        UUID id,
        String title,
        int version,
        Instant createdAt
) {}
