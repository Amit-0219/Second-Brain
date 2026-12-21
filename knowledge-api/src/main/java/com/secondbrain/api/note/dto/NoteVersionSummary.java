package com.secondbrain.api.note.dto;

import java.time.Instant;

public record NoteVersionSummary(int version, String title, Instant createdAt) {}
