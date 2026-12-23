package com.secondbrain.api.question;

import com.secondbrain.api.question.dto.QuestionRequest;
import com.secondbrain.api.question.dto.QuestionResponse;
import com.secondbrain.api.question.dto.QuestionVersionSummary;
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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/questions")
public class QuestionController {

    private final QuestionService service;

    public QuestionController(QuestionService service) {
        this.service = service;
    }

    @PostMapping
    public ResponseEntity<QuestionResponse> create(@RequestHeader("Idempotency-Key") UUID key,
                                                   @Valid @RequestBody QuestionRequest request) {
        var result = service.create(key, request);
        return ResponseEntity.status(result.status()).body(result.body());
    }

    @PutMapping("/{id}")
    public ResponseEntity<QuestionResponse> update(@PathVariable("id") UUID id,
                                                   @RequestHeader("Idempotency-Key") UUID key,
                                                   @Valid @RequestBody QuestionRequest request) {
        var result = service.update(id, key, request);
        return ResponseEntity.status(result.status()).body(result.body());
    }

    @GetMapping("/{id}")
    public QuestionResponse get(@PathVariable("id") UUID id) {
        return service.get(id, null);
    }

    @GetMapping("/{id}/versions")
    public List<QuestionVersionSummary> history(@PathVariable("id") UUID id) {
        return service.history(id);
    }

    @GetMapping("/{id}/versions/{version}")
    public QuestionResponse getVersion(@PathVariable("id") UUID id, @PathVariable("version") @Positive int version) {
        return service.get(id, version);
    }

    @ExceptionHandler(QuestionService.NotFound.class)
    public ProblemDetail notFound() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "Question or version not found.");
    }

    @ExceptionHandler(QuestionService.InvalidQuestion.class)
    public ProblemDetail invalid(QuestionService.InvalidQuestion error) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, error.getMessage());
    }

    @ExceptionHandler(QuestionService.Conflict.class)
    public ProblemDetail conflict(QuestionService.Conflict error) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, error.getMessage());
    }
}
