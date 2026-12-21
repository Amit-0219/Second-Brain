package com.secondbrain.api.note;

import com.secondbrain.api.note.dto.CreateNoteRequest;
import com.secondbrain.api.note.dto.NoteWriteResponse;
import com.secondbrain.api.note.dto.GetNoteResponse;
import com.secondbrain.api.note.dto.NoteVersionSummary;
import com.secondbrain.api.note.dto.UpdateNoteRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
public class NoteController {

    private final NoteService noteService;

    public NoteController(NoteService noteService) {
        this.noteService = noteService;
    }

    @GetMapping("/notes/{id}")
    public ResponseEntity<GetNoteResponse> getNote(@PathVariable("id") UUID id) {
        return ResponseEntity.of(noteService.getNote(id));
    }

    @GetMapping("/notes/{id}/versions")
    public List<NoteVersionSummary> listVersions(@PathVariable("id") UUID id) {
        return noteService.listVersions(id);
    }

    @GetMapping("/notes/{id}/versions/{version}")
    public ResponseEntity<GetNoteResponse> getVersion(
            @PathVariable("id") UUID id,
            @PathVariable("version") @Positive int version) {
        return ResponseEntity.of(noteService.getVersion(id, version));
    }

    @PostMapping("/notes")
    public ResponseEntity<NoteWriteResponse> createNote(
            @RequestHeader("Idempotency-Key") UUID key,
            @Valid @RequestBody CreateNoteRequest request) {
        var result = noteService.createNote(key, request);
        return ResponseEntity.status(result.status()).body(result.body());
    }

    @PutMapping("/notes/{id}")
    public ResponseEntity<NoteWriteResponse> updateNote(
            @PathVariable("id") UUID id,
            @RequestHeader("Idempotency-Key") UUID key,
            @Valid @RequestBody UpdateNoteRequest request) {
        var result = noteService.updateNote(id, key, request);
        return ResponseEntity.status(result.status()).body(result.body());
    }

    @ExceptionHandler(NoteService.NoteNotFound.class)
    public ProblemDetail handleNoteNotFound() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "Note not found.");
    }

    @ExceptionHandler(NoteService.VersionConflict.class)
    public ProblemDetail handleVersionConflict() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "The note has changed. Retrieve the latest version.");
    }

    @ExceptionHandler(NoteService.IdempotencyConflict.class)
    public ProblemDetail handleIdempotencyConflict() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                "This Idempotency-Key was already used for a different note request.");
    }
}
