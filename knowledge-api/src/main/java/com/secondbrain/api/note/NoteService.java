package com.secondbrain.api.note;

import com.secondbrain.api.knowledge.IdempotencyRepository;
import com.secondbrain.api.knowledge.IdempotencyRepository.WriteResult;
import com.secondbrain.api.knowledge.KnowledgeMetadataService;
import com.secondbrain.api.knowledge.KnowledgeMetadataService.Metadata;
import com.secondbrain.api.knowledge.hashing.ContentHashes;
import com.secondbrain.api.knowledge.hashing.Sha256;
import com.secondbrain.api.note.dto.CreateNoteRequest;
import com.secondbrain.api.note.dto.NoteWriteResponse;
import com.secondbrain.api.note.dto.GetNoteResponse;
import com.secondbrain.api.note.dto.NoteVersionSummary;
import com.secondbrain.api.note.dto.UpdateNoteRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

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
    private final KnowledgeMetadataService metadata;

    public NoteService(NoteRepository notes, IdempotencyRepository idempotency, KnowledgeMetadataService metadata) {
        this.metadata = metadata;
        this.notes = notes;
        this.idempotency = idempotency;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Optional<GetNoteResponse> getNote(UUID id) {
        return notes.findLatest(id).map(this::response);
    }

    public List<NoteVersionSummary> listVersions(UUID id) {
        var versions = notes.findVersions(id);
        if (versions.isEmpty()) {
            throw new NoteNotFound();
        }
        return versions;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Optional<GetNoteResponse> getVersion(UUID id, int version) {
        return notes.findVersion(id, version).map(this::response);
    }

    private GetNoteResponse response(NoteRepository.Snapshot snapshot) {
        var attributes = metadata.read(snapshot.id());
        return new GetNoteResponse(snapshot.id(), snapshot.title(), snapshot.content(), snapshot.version(),
                snapshot.createdAt(), attributes.classification(), attributes.tags());
    }

    @Transactional
    public WriteResult<NoteWriteResponse> createNote(UUID key, CreateNoteRequest request) {
        var attributes = new Metadata(request.classification(), request.tags());
        String requestHash = requestHash(request.title(), request.content(), attributes);
        var note = new NoteWriteResponse(UUID.randomUUID(), request.title(), 1,
                Instant.now().truncatedTo(ChronoUnit.MICROS), attributes.classification(), attributes.tags());
        var result = new WriteResult<>(201, note);

        if (!idempotency.claim("CREATE_NOTE", key, requestHash, result)) {
            return replay("CREATE_NOTE", key, requestHash);
        }

        notes.insertItem(note);
        if (attributes.classification() != null || !attributes.tags().isEmpty()) {
            metadata.save(note.id(), attributes);
        }
        append(note, request.content(), note.createdAt());
        notes.audit(null, note, note.createdAt());
        notes.enqueue("NOTE_CREATED", note, note.createdAt());
        return result;
    }

    @Transactional
    public WriteResult<NoteWriteResponse> updateNote(UUID id, UUID key, UpdateNoteRequest request) {
        var attributes = new Metadata(request.classification(), request.tags());
        String requestHash = requestHash(id, request, attributes);
        // Metadata replacements do not advance the version, so serialize them on the item.
        if (!notes.lockItem(id)) {
            throw new NoteNotFound();
        }
        var current = notes.findLatest(id).orElseThrow(NoteNotFound::new);
        var previous = metadata.read(id);
        boolean changed = !current.title().equals(request.title()) || !current.content().equals(request.content());
        int version = changed ? current.version() + 1 : current.version();
        var note = new NoteWriteResponse(id, request.title(), version, current.createdAt(),
                attributes.classification(), attributes.tags());
        var result = new WriteResult<>(200, note);

        // A successful retry must replay even if later edits have advanced the version.
        if (!idempotency.claim("UPDATE_NOTE", key, requestHash, result)) {
            return replay("UPDATE_NOTE", key, requestHash);
        }
        if (request.expectedVersion() != current.version()) {
            throw new VersionConflict();
        }
        boolean metadataChanged = !previous.equals(attributes);
        if (!changed && !metadataChanged) {
            return result;
        }
        var before = new NoteWriteResponse(id, current.title(), current.version(), current.createdAt(),
                previous.classification(), previous.tags());
        var now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        if (changed) {
            append(note, request.content(), now);
        }
        if (metadataChanged) {
            metadata.save(id, attributes);
        }
        notes.audit(before, note, now);
        notes.enqueue(changed ? "NOTE_UPDATED" : "KNOWLEDGE_METADATA_UPDATED", note, now);
        return result;
    }

    private WriteResult<NoteWriteResponse> replay(String operation, UUID key, String requestHash) {
        var previous = idempotency.find(operation, key, NoteWriteResponse.class);
        if (!previous.requestHash().equals(requestHash)) {
            throw new IdempotencyConflict();
        }
        return previous.result();
    }

    private void append(NoteWriteResponse note, String content, Instant occurredAt) {
        if (!notes.appendVersion(note, content, ContentHashes.note(note.title(), content), occurredAt)) {
            throw new VersionConflict();
        }
    }

    static String requestHash(String title, String content, Metadata attributes) {
        var digest = Sha256.newDigest();
        if (attributes.classification() == null && attributes.tags().isEmpty()) {
            // Preserve existing keys exactly when there is no metadata.
            Sha256.field(digest, title);
            digest.update(content.getBytes(StandardCharsets.UTF_8));
        } else {
            // A null prefix cannot be a valid legacy title length.
            Sha256.field(digest, null);
            Sha256.field(digest, title);
            Sha256.field(digest, content);
            Sha256.field(digest, attributes.classification() == null ? null : attributes.classification().name());
            attributes.tags().forEach(tag -> Sha256.field(digest, tag));
        }
        return Sha256.hex(digest);
    }

    private static String requestHash(UUID id, UpdateNoteRequest request, Metadata attributes) {
        String input = id + ":" + request.expectedVersion() + ":"
                + requestHash(request.title(), request.content(), attributes);
        var digest = Sha256.newDigest();
        digest.update(input.getBytes(StandardCharsets.UTF_8));
        return Sha256.hex(digest);
    }

    public static class NoteNotFound extends RuntimeException {}

    public static class VersionConflict extends RuntimeException {}

    public static class IdempotencyConflict extends RuntimeException {}
}
