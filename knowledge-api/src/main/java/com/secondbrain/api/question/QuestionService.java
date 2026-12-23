package com.secondbrain.api.question;

import com.secondbrain.api.knowledge.IdempotencyRepository;
import com.secondbrain.api.knowledge.IdempotencyRepository.WriteResult;
import com.secondbrain.api.knowledge.KnowledgeMetadataService;
import com.secondbrain.api.knowledge.KnowledgeMetadataService.Metadata;
import com.secondbrain.api.knowledge.hashing.ContentHashes;
import com.secondbrain.api.knowledge.hashing.ContentHashes.QuestionOption;
import com.secondbrain.api.knowledge.hashing.Sha256;
import com.secondbrain.api.question.dto.QuestionRequest;
import com.secondbrain.api.question.dto.QuestionResponse;
import com.secondbrain.api.question.dto.QuestionVersionSummary;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

@Service
public class QuestionService {

    private final QuestionRepository questions;
    private final KnowledgeMetadataService metadata;
    private final IdempotencyRepository idempotency;
    private final JsonMapper json;

    public QuestionService(QuestionRepository questions, KnowledgeMetadataService metadata,
                           IdempotencyRepository idempotency, JsonMapper json) {
        this.questions = questions;
        this.metadata = metadata;
        this.idempotency = idempotency;
        this.json = json;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public QuestionResponse get(UUID id, Integer version) {
        var snapshot = questions.find(id, version).orElseThrow(NotFound::new);
        return response(id, snapshot, metadata.read(id));
    }

    public List<QuestionVersionSummary> history(UUID id) {
        var versions = questions.history(id);
        if (versions.isEmpty()) {
            throw new NotFound();
        }
        return versions;
    }

    @Transactional
    public WriteResult<QuestionResponse> create(UUID key, QuestionRequest request) {
        if (request.expectedVersion() != null) {
            throw new InvalidQuestion("expectedVersion applies only to updates.");
        }
        var options = validatedOptions(request);
        var attributes = new Metadata(request.classification(), request.tags());
        String contentHash = ContentHashes.question(request.question(), request.answer(), request.rationale(), options);
        String requestHash = requestHash(null, request, contentHash, attributes);
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        var question = new QuestionResponse(UUID.randomUUID(), request.question(), request.answer(), request.rationale(),
                options, attributes.classification(), attributes.tags(), status(request.answer()), 1, now, now);
        var result = new WriteResult<>(201, question);
        if (!idempotency.claim("CREATE_QUESTION", key, requestHash, result)) {
            return replay("CREATE_QUESTION", key, requestHash);
        }
        questions.insertItem(question.id(), now);
        metadata.save(question.id(), attributes);
        append(question, contentHash);
        questions.recordChange(null, question, "QUESTION_CREATED", now);
        return result;
    }

    @Transactional
    public WriteResult<QuestionResponse> update(UUID id, UUID key, QuestionRequest request) {
        if (request.expectedVersion() == null) {
            throw new InvalidQuestion("expectedVersion is required.");
        }
        var options = validatedOptions(request);
        String contentHash = ContentHashes.question(request.question(), request.answer(), request.rationale(), options);
        // Serialize item-level edits, which do not advance the content version.
        if (!questions.lockItem(id)) {
            throw new NotFound();
        }
        var current = questions.find(id, null).orElseThrow(NotFound::new);
        var previous = metadata.read(id);
        var attributes = new Metadata(request.classification(), request.tags());
        String requestHash = requestHash(id, request, contentHash, attributes);
        boolean changed = !contentHash.equals(current.contentHash());
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        var question = new QuestionResponse(id, request.question(), request.answer(), request.rationale(), options,
                attributes.classification(), attributes.tags(), status(request.answer()),
                changed ? current.version() + 1 : current.version(), current.createdAt(),
                changed ? now : current.versionCreatedAt());
        var result = new WriteResult<>(200, question);
        // Replay before checking the version, including retries after subsequent edits.
        if (!idempotency.claim("UPDATE_QUESTION", key, requestHash, result)) {
            return replay("UPDATE_QUESTION", key, requestHash);
        }
        if (request.expectedVersion() != current.version()) {
            throw new Conflict("Question has changed. Retrieve the latest version.");
        }
        if (!changed && attributes.equals(previous)) {
            return result;
        }
        var before = response(id, current, previous);
        if (changed) {
            append(question, contentHash);
        }
        if (!attributes.equals(previous)) {
            metadata.save(id, attributes);
        }
        questions.recordChange(before, question, changed ? "QUESTION_UPDATED" : "KNOWLEDGE_METADATA_UPDATED", now);
        return result;
    }

    private void append(QuestionResponse question, String contentHash) {
        if (!questions.append(question, contentHash)) {
            throw new Conflict("Another writer already saved this version.");
        }
    }

    private QuestionResponse response(UUID id, QuestionRepository.Snapshot snapshot, Metadata attributes) {
        return new QuestionResponse(id, snapshot.question(), snapshot.answer(), snapshot.rationale(),
                questions.options(snapshot.versionId()), attributes.classification(), attributes.tags(),
                status(snapshot.answer()), snapshot.version(), snapshot.createdAt(), snapshot.versionCreatedAt());
    }

    private static String status(String answer) {
        return answer == null ? "PENDING" : "COMPLETED";
    }

    private static List<QuestionOption> validatedOptions(QuestionRequest request) {
        if (request.answer() != null && request.answer().isBlank()) {
            throw new InvalidQuestion("Provide a non-blank answer or null for a pending question.");
        }
        var options = request.options();
        var optionTexts = new HashSet<String>();
        for (var option : options) {
            if (option.optionText() == null || option.optionText().isBlank() || !optionTexts.add(option.optionText())) {
                throw new InvalidQuestion("Each optionText must be non-blank and unique.");
            }
        }
        if (request.answer() != null && !optionTexts.isEmpty() && !optionTexts.contains(request.answer())) {
            throw new InvalidQuestion("The answer must match a supplied optionText.");
        }
        return options.stream().sorted(Comparator.comparing(QuestionOption::optionText)).toList();
    }

    private WriteResult<QuestionResponse> replay(String operation, UUID key, String requestHash) {
        var stored = idempotency.find(operation, key, QuestionResponse.class);
        if (!stored.requestHash().equals(requestHash)) {
            throw new Conflict("Idempotency-Key was already used for a different request.");
        }
        return stored.result();
    }

    private String requestHash(UUID id, QuestionRequest request, String contentHash, Metadata attributes) {
        var input = new RequestIdentity(id, request.expectedVersion(), contentHash, attributes);
        var digest = Sha256.newDigest();
        digest.update(json.writeValueAsBytes(input));
        return Sha256.hex(digest);
    }

    private record RequestIdentity(UUID id, Integer expectedVersion, String contentHash, Metadata metadata) {}

    public static class NotFound extends RuntimeException {}

    public static class InvalidQuestion extends RuntimeException {
        public InvalidQuestion(String message) {
            super(message);
        }
    }

    public static class Conflict extends RuntimeException {
        public Conflict(String message) {
            super(message);
        }
    }
}
