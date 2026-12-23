package com.secondbrain.api.note;

import com.secondbrain.api.knowledge.IdempotencyRepository;
import com.secondbrain.api.knowledge.IdempotencyRepository.WriteResult;
import com.secondbrain.api.knowledge.hashing.ContentHashes;
import com.secondbrain.api.knowledge.hashing.Sha256;
import com.secondbrain.api.note.dto.CreateNoteRequest;
import com.secondbrain.api.note.dto.NoteWriteResponse;
import com.secondbrain.api.note.dto.GetNoteResponse;
import com.secondbrain.api.note.dto.NoteVersionSummary;
import com.secondbrain.api.note.dto.UpdateNoteRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class NoteService {

    private final NoteRepository notes;
    private final IdempotencyRepository idempotency;

    public NoteService(NoteRepository notes, IdempotencyRepository idempotency) {
        this.notes = notes;
        this.idempotency = idempotency;
    }

    public Optional<GetNoteResponse> getNote(UUID id) {
        return notes.findLatest(id);
    }

    public List<NoteVersionSummary> listVersions(UUID id) {
        var versions = notes.findVersions(id);
        if (versions.isEmpty()) {
            throw new NoteNotFound();
        }
        return versions;
    }

    public Optional<GetNoteResponse> getVersion(UUID id, int version) {
        return notes.findVersion(id, version);
    }

    @Transactional
    public WriteResult<NoteWriteResponse> createNote(UUID key, CreateNoteRequest request) {
        String requestHash = requestHash(request);
        var note = new NoteWriteResponse(UUID.randomUUID(), request.title(), 1,
                Instant.now().truncatedTo(ChronoUnit.MICROS));
        var result = new WriteResult<>(201, note);

        if (!idempotency.claim("CREATE_NOTE", key, requestHash, result)) {
            return replay("CREATE_NOTE", key, requestHash);
        }

        notes.insertItem(note);
        append(null, note, request.content(), note.createdAt());
        return result;
    }

    @Transactional
    public WriteResult<NoteWriteResponse> updateNote(UUID id, UUID key, UpdateNoteRequest request) {
        String requestHash = requestHash(id, request);
        var current = notes.findLatest(id).orElseThrow(NoteNotFound::new);
        boolean changed = !current.title().equals(request.title()) || !current.content().equals(request.content());
        int version = changed ? current.version() + 1 : current.version();
        var note = new NoteWriteResponse(id, request.title(), version, current.createdAt());
        var result = new WriteResult<>(200, note);

        // A successful retry must replay even if later edits have advanced the version.
        if (!idempotency.claim("UPDATE_NOTE", key, requestHash, result)) {
            return replay("UPDATE_NOTE", key, requestHash);
        }
        if (request.expectedVersion() != current.version()) {
            throw new VersionConflict();
        }
        if (changed) {
            var before = new NoteWriteResponse(id, current.title(), current.version(), current.createdAt());
            append(before, note, request.content(), Instant.now().truncatedTo(ChronoUnit.MICROS));
        }
        return result;
    }

    private WriteResult<NoteWriteResponse> replay(String operation, UUID key, String requestHash) {
        var previous = idempotency.find(operation, key, NoteWriteResponse.class);
        if (!previous.requestHash().equals(requestHash)) {
            throw new IdempotencyConflict();
        }
        return previous.result();
    }

    private void append(NoteWriteResponse before, NoteWriteResponse after, String content, Instant occurredAt) {
        // Another writer may have committed the same version since our read.
        if (!notes.appendVersion(after, content, ContentHashes.note(after.title(), content), occurredAt)) {
            throw new VersionConflict();
        }
        notes.audit(before, after, occurredAt);
        notes.enqueue(before == null ? "NOTE_CREATED" : "NOTE_UPDATED", after, occurredAt);
    }

    static String requestHash(CreateNoteRequest request) {
        // Prefix the title length so ("ab", "c") and ("a", "bc") are distinct.
        byte[] title = request.title().getBytes(StandardCharsets.UTF_8);
        var digest = Sha256.newDigest();
        digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(title.length).array());
        digest.update(title);
        digest.update(request.content().getBytes(StandardCharsets.UTF_8));
        return Sha256.hex(digest);
    }

    // Keep the original request encoding so stored idempotency keys survive the V6 migration.
    private static String requestHash(UUID id, UpdateNoteRequest request) {
        String input = id + ":" + request.expectedVersion() + ":"
                + requestHash(new CreateNoteRequest(request.title(), request.content()));
        var digest = Sha256.newDigest();
        digest.update(input.getBytes(StandardCharsets.UTF_8));
        return Sha256.hex(digest);
    }

    public static class NoteNotFound extends RuntimeException {}

    public static class VersionConflict extends RuntimeException {}

    public static class IdempotencyConflict extends RuntimeException {}
}
