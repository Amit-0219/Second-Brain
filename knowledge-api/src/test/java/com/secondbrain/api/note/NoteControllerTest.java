package com.secondbrain.api.note;

import com.secondbrain.api.knowledge.hashing.ContentHashes;
import com.secondbrain.api.knowledge.KnowledgeMetadataService.Classification;
import com.secondbrain.api.note.dto.CreateNoteRequest;
import com.secondbrain.api.note.dto.NoteWriteResponse;
import com.secondbrain.api.note.dto.GetNoteResponse;
import com.secondbrain.api.note.dto.NoteVersionSummary;
import com.secondbrain.api.note.dto.UpdateNoteRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:tc:postgresql:16:///notes_test",
        "spring.datasource.driver-class-name=org.testcontainers.jdbc.ContainerDatabaseDriver"
})
class NoteControllerTest {

    private static final String BODY = """
            {"title":"Learning Spring Boot","content":"Flyway tracks migrations."}
            """;

    @Autowired private JdbcTemplate jdbc;
    @Autowired private JsonMapper json;
    @Autowired private NoteService service;

    private MockMvc mvc;
    private final UUID key = UUID.randomUUID();

    @BeforeEach
    void setUp(@Autowired WebApplicationContext context) {
        assertEquals("jdbc:tc:postgresql:16:///notes_test", context.getEnvironment().getProperty("spring.datasource.url"));
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        jdbc.execute("""
                TRUNCATE idempotency_record, tag, knowledge_item, audit_log, outbox_event CASCADE
                """);
    }

    private ResultActions submit(UUID requestKey, String body) throws Exception {
        return mvc.perform(post("/notes").header("Idempotency-Key", requestKey.toString())
                .contentType(APPLICATION_JSON).content(body));
    }

    private NoteWriteResponse create(UUID requestKey, String body) throws Exception {
        var result = submit(requestKey, body).andExpect(status().isCreated()).andReturn();
        return json.readValue(result.getResponse().getContentAsByteArray(), NoteWriteResponse.class);
    }

    private GetNoteResponse read(UUID id) throws Exception {
        var result = mvc.perform(get("/notes/{id}", id)).andExpect(status().isOk()).andReturn();
        return json.readValue(result.getResponse().getContentAsByteArray(), GetNoteResponse.class);
    }

    @Test
    void readsCreatedNoteWithoutAdditionalWrites() throws Exception {
        var note = create(key, BODY);
        assertEquals(new GetNoteResponse(note.id(), note.title(), "Flyway tracks migrations.", 1, note.createdAt()),
                read(note.id()));
        assertRowCounts(1);
    }

    @Test
    void readsHighestVersionAndKeepsOriginalCreationTime() throws Exception {
        var note = create(key, BODY);
        UUID versionId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO knowledge_version
                    (id, knowledge_item_id, version_number, content_hash, created_at)
                VALUES (?, ?, 2, ?, now() - interval '1 minute')
                """, versionId, note.id(), ContentHashes.note(note.title(), "Updated"));
        jdbc.update("INSERT INTO note_version (knowledge_version_id, title, content) VALUES (?, ?, ?)",
                versionId, note.title(), "Updated");
        assertEquals(new GetNoteResponse(note.id(), note.title(), "Updated", 2, note.createdAt()), read(note.id()));
    }

    @Test
    void rejectsUnknownIdAndMalformedUuid() throws Exception {
        mvc.perform(get("/notes/{id}", UUID.randomUUID())).andExpect(status().isNotFound());
        mvc.perform(get("/notes/not-a-uuid")).andExpect(status().isBadRequest());
    }

    @Test
    void excludesOtherItemTypesEvenWithNoteMetadata() throws Exception {
        var note = create(key, BODY);
        jdbc.update("UPDATE knowledge_item SET type = 'DOCUMENT' WHERE id = ?", note.id());
        mvc.perform(get("/notes/{id}", note.id())).andExpect(status().isNotFound());
    }

    private GetNoteResponse readVersion(UUID id, int version) throws Exception {
        var result = mvc.perform(get("/notes/{id}/versions/{version}", id, version))
                .andExpect(status().isOk()).andReturn();
        return json.readValue(result.getResponse().getContentAsByteArray(), GetNoteResponse.class);
    }

    @Test
    void listsOnlyThisNotesVersionsNewestFirstAndReadsHistoricalSnapshots() throws Exception {
        var note = create(key, BODY);
        create(UUID.randomUUID(), BODY);
        edit(note.id(), UUID.randomUUID(), new UpdateNoteRequest("Revised", "Second draft", 1));
        var editedAt = jdbc.queryForObject("""
                SELECT created_at FROM knowledge_version WHERE knowledge_item_id = ? AND version_number = 2
                """, java.sql.Timestamp.class, note.id()).toInstant();

        var list = mvc.perform(get("/notes/{id}/versions", note.id())).andExpect(status().isOk()).andReturn();
        var expected = new NoteVersionSummary[] {
                new NoteVersionSummary(2, "Revised", editedAt),
                new NoteVersionSummary(1, note.title(), note.createdAt())
        };
        assertEquals(json.valueToTree(expected), json.readTree(list.getResponse().getContentAsByteArray()));
        assertEquals(new GetNoteResponse(note.id(), note.title(), "Flyway tracks migrations.", 1, note.createdAt()),
                readVersion(note.id(), 1));
        assertEquals(new GetNoteResponse(note.id(), "Revised", "Second draft", 2, editedAt),
                readVersion(note.id(), 2));
        assertEquals(note.createdAt(), read(note.id()).createdAt());
    }

    @Test
    void historyReturnsNotFoundForMissingVersionsUnknownNotesAndOtherTypes() throws Exception {
        var note = create(key, BODY);
        mvc.perform(get("/notes/{id}/versions/2", note.id())).andExpect(status().isNotFound());
        jdbc.update("UPDATE knowledge_item SET type = 'DOCUMENT' WHERE id = ?", note.id());
        for (UUID id : Set.of(note.id(), UUID.randomUUID())) {
            mvc.perform(get("/notes/{id}/versions", id)).andExpect(status().isNotFound());
            mvc.perform(get("/notes/{id}/versions/1", id)).andExpect(status().isNotFound());
        }
        assertRowCounts(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "abc"})
    void rejectsInvalidVersionNumbers(String version) throws Exception {
        mvc.perform(get("/notes/{id}/versions/{version}", UUID.randomUUID(), version))
                .andExpect(status().isBadRequest());
    }

    private void assertRowCounts(int expected) {
        jdbc.queryForList("""
                SELECT count(*) FROM knowledge_item UNION ALL
                SELECT count(*) FROM knowledge_version UNION ALL
                SELECT count(*) FROM note_version UNION ALL
                SELECT count(*) FROM audit_log UNION ALL
                SELECT count(*) FROM outbox_event UNION ALL
                SELECT count(*) FROM idempotency_record
                """, Long.class).forEach(count -> assertEquals((long) expected, count.longValue()));
    }

    @Test
    void storesNoteAuditAndThinEventAndReplaysOriginalResponse() throws Exception {
        var note = create(key, BODY);
        assertEquals("Learning Spring Boot", note.title());
        assertEquals(1, note.version());
        assertEquals(note, create(key, """
                {"content":"Flyway tracks migrations.", "title":"Learning Spring Boot"}
                """));
        assertRowCounts(1);
        assertEquals(1, jdbc.queryForObject("""
                SELECT count(*) FROM knowledge_item i
                JOIN knowledge_version v ON v.knowledge_item_id = i.id
                JOIN note_version m ON m.knowledge_version_id = v.id
                JOIN audit_log a ON a.entity_id = i.id
                JOIN outbox_event e ON e.payload->>'knowledgeItemId' = i.id::text
                JOIN idempotency_record r ON r.response_body->>'id' = i.id::text
                WHERE i.id = ? AND i.type = 'NOTE' AND i.status = 'ACTIVE'
                  AND m.title = ? AND v.version_number = 1 AND v.created_at = i.created_at
                  AND m.content = 'Flyway tracks migrations.' AND v.content_hash = ?
                  AND a.action = 'CREATE' AND a.after_state = r.response_body
                  AND r.idempotency_key = ? AND r.response_status = 201
                  AND e.status = 'PENDING' AND e.event_type = 'NOTE_CREATED'
                  AND e.payload = jsonb_build_object('eventId',e.id,'eventType',e.event_type,
                      'knowledgeItemId',i.id,'version',1,'occurredAt',r.response_body->>'createdAt')
                  AND i.created_at = (r.response_body->>'createdAt')::timestamptz
                """, Integer.class, note.id(), note.title(), ContentHashes.note(note.title(), "Flyway tracks migrations."), key));
    }

    @Test
    void rejectsKeyReuseWithChangedInputButAllowsIntentionalDuplicates() throws Exception {
        var first = create(key, BODY);
        submit(key, BODY.replace("Learning", "Studying")).andExpect(status().isConflict());
        submit(key, BODY.replace("migrations", "changes")).andExpect(status().isConflict());
        assertEquals(first, create(key, BODY));
        assertNotEquals(first.id(), create(UUID.randomUUID(), BODY).id());
        assertRowCounts(2);
    }

    @Test
    void simultaneousRetriesCreateOneNote() throws Exception {
        var start = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<NoteWriteResponse> call = () -> {
                start.await(10, TimeUnit.SECONDS);
                return create(key, BODY);
            };
            var first = pool.submit(call);
            var second = pool.submit(call);
            assertEquals(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS));
        }
        assertRowCounts(1);
    }

    @Test
    void failureAtOutboxRollsBackEveryWriteAndFreesKeyForRetry() throws Exception {
        jdbc.execute("ALTER TABLE outbox_event ADD CONSTRAINT test_failure CHECK (false)");
        try {
            assertThrows(DataIntegrityViolationException.class,
                    () -> service.createNote(key, json.readValue(BODY, CreateNoteRequest.class)));
            assertRowCounts(0);
        } finally {
            jdbc.execute("ALTER TABLE outbox_event DROP CONSTRAINT test_failure");
        }
        create(key, BODY);
        assertRowCounts(1);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"invalid", " "})
    void requiresUuidKey(String header) throws Exception {
        var request = post("/notes").contentType(APPLICATION_JSON).content(BODY);
        if (header != null) {
            request.header("Idempotency-Key", header);
        }
        mvc.perform(request).andExpect(status().isBadRequest());
        assertRowCounts(0);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            title   | {"content":"Text"}
            title   | {"title":null,"content":"Text"}
            title   | {"title":"","content":"Text"}
            title   | {"title":"   ","content":"Text"}
            content | {"title":"Note"}
            content | {"title":"Note","content":null}
            content | {"title":"Note","content":""}
            content | {"title":"Note","content":"   "}
            """)
    void rejectsInvalidField(String field, String body) throws Exception {
        var result = submit(key, body).andExpect(status().isBadRequest()).andReturn();
        var error = assertInstanceOf(MethodArgumentNotValidException.class, result.getResolvedException());
        assertTrue(error.getBindingResult().hasFieldErrors(field));
        assertRowCounts(0);
    }

    @Test
    void rejectsMalformedJson() throws Exception {
        submit(key, "{").andExpect(status().isBadRequest());
        assertRowCounts(0);
    }

    private ResultActions update(UUID id, UUID requestKey, UpdateNoteRequest request) throws Exception {
        return mvc.perform(put("/notes/{id}", id).header("Idempotency-Key", requestKey.toString())
                .contentType(APPLICATION_JSON).content(json.writeValueAsBytes(request)));
    }

    private NoteWriteResponse edit(UUID id, UUID requestKey, UpdateNoteRequest request) throws Exception {
        var result = update(id, requestKey, request).andExpect(status().isOk()).andReturn();
        return json.readValue(result.getResponse().getContentAsByteArray(), NoteWriteResponse.class);
    }

    @Test
    void preservesTitlesAndContentAndReplaysAfterLaterEdits() throws Exception {
        var note = create(key, BODY);
        var rename = new UpdateNoteRequest("Renamed", "Flyway tracks migrations.", 1);
        var renamed = edit(note.id(), key, rename);
        assertEquals(new NoteWriteResponse(note.id(), "Renamed", 2, note.createdAt()), renamed);
        edit(note.id(), UUID.randomUUID(), new UpdateNoteRequest("Renamed", "New content", 2));
        assertEquals(renamed, edit(note.id(), key, rename));
        assertEquals(new GetNoteResponse(note.id(), "Renamed", "New content", 3, note.createdAt()), read(note.id()));
        assertEquals(java.util.List.of("Learning Spring Boot:Flyway tracks migrations.",
                "Renamed:Flyway tracks migrations.", "Renamed:New content"), jdbc.queryForList("""
                SELECT m.title || ':' || m.content FROM knowledge_version v
                JOIN note_version m ON m.knowledge_version_id = v.id
                WHERE v.knowledge_item_id = ? ORDER BY v.version_number
                """, String.class, note.id()));
        assertEquals(2, jdbc.queryForObject("""
                SELECT count(*) FROM outbox_event e JOIN audit_log a
                  ON a.entity_id::text = e.payload->>'knowledgeItemId'
                 AND a.after_state->>'version' = e.payload->>'version'
                WHERE a.action = 'UPDATE' AND e.event_type = 'NOTE_UPDATED' AND e.status = 'PENDING'
                  AND (a.before_state->>'version')::int + 1 = (a.after_state->>'version')::int
                  AND NOT (jsonb_exists(e.payload, 'title') OR jsonb_exists(e.payload, 'content'))
                """, Integer.class));
    }

    @Test
    void unchangedNoteDoesNotCreateVersionOrEvent() throws Exception {
        var note = create(key, BODY);
        var same = new UpdateNoteRequest(note.title(), "Flyway tracks migrations.", 1);
        assertEquals(note, edit(note.id(), key, same));
        assertEquals(note, edit(note.id(), key, same));
        jdbc.queryForList("""
                SELECT count(*) FROM knowledge_version UNION ALL
                SELECT count(*) FROM note_version UNION ALL
                SELECT count(*) FROM audit_log UNION ALL
                SELECT count(*) FROM outbox_event
                """, Long.class).forEach(count -> assertEquals(1L, count.longValue()));
    }

    @Test
    void rejectsInvalidUnknownStaleAndMismatchedUpdates() throws Exception {
        var note = create(key, BODY);
        var change = new UpdateNoteRequest("A", "B", 1);
        update(UUID.randomUUID(), key, change).andExpect(status().isNotFound());
        update(note.id(), key, new UpdateNoteRequest("A", "B", 0)).andExpect(status().isBadRequest());
        update(note.id(), key, new UpdateNoteRequest(" ", "B", 1)).andExpect(status().isBadRequest());
        mvc.perform(put("/notes/{id}", note.id()).contentType(APPLICATION_JSON)
                .content(json.writeValueAsBytes(change))).andExpect(status().isBadRequest());
        edit(note.id(), key, change);
        update(note.id(), UUID.randomUUID(), change).andExpect(status().isConflict());
        update(note.id(), key, new UpdateNoteRequest("A", "B", 2)).andExpect(status().isConflict());
        update(note.id(), key, new UpdateNoteRequest("A", "C", 1)).andExpect(status().isConflict());
        var other = create(UUID.randomUUID(), BODY);
        update(other.id(), key, change).andExpect(status().isConflict());
        assertEquals(1, read(other.id()).version());
    }

    @Test
    void concurrentEditorsCannotOverwriteEachOther() throws Exception {
        var note = create(key, BODY);
        var start = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<Integer> edit = () -> {
                start.await(10, TimeUnit.SECONDS);
                return update(note.id(), UUID.randomUUID(), new UpdateNoteRequest("Title", "Edited", 1))
                        .andReturn().getResponse().getStatus();
            };
            var a = pool.submit(edit);
            var b = pool.submit(edit);
            assertEquals(Set.of(200, 409), Set.of(a.get(15, TimeUnit.SECONDS), b.get(15, TimeUnit.SECONDS)));
        }
        assertEquals(2, read(note.id()).version());
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM idempotency_record", Integer.class));
    }

    @Test
    void outboxFailureRollsBackUpdateAndAllowsRetry() throws Exception {
        var note = create(key, BODY);
        var request = new UpdateNoteRequest("Title", "Edited", 1);
        jdbc.execute("ALTER TABLE outbox_event ADD CONSTRAINT test_failure CHECK (event_type <> 'NOTE_UPDATED')");
        try {
            assertThrows(DataIntegrityViolationException.class, () -> service.updateNote(note.id(), key, request));
            assertRowCounts(1);
        } finally {
            jdbc.execute("ALTER TABLE outbox_event DROP CONSTRAINT test_failure");
        }
        assertEquals(2, edit(note.id(), key, request).version());
    }

    @Test
    void normalizesMetadataForRetriesAndRejectsDifferentMetadata() throws Exception {
        String body = """
                {"title":"A","content":"B","classification":"PREFERENCE","tags":["pizza","food","food"]}
                """;
        var note = create(key, body);
        assertEquals(List.of("food", "pizza"), note.tags());
        assertEquals(Classification.PREFERENCE, read(note.id()).classification());
        assertEquals(note, create(key, body.replace("\"pizza\",\"food\",\"food\"", "\"food\",\"pizza\"")));
        submit(key, body.replace("PREFERENCE", "FACT")).andExpect(status().isConflict());
        submit(key, body.replace("pizza", "pasta")).andExpect(status().isConflict());
        assertEquals(note, edit(note.id(), key, new UpdateNoteRequest("A", "B", 1,
                Classification.PREFERENCE, List.of("pizza", "food"))));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM outbox_event", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM audit_log", Integer.class));
    }

    @Test
    void metadataChangesAreAuditedAndHistoricalReadsUseCurrentMetadata() throws Exception {
        var note = create(key, BODY);
        var change = new UpdateNoteRequest(note.title(), "Flyway tracks migrations.", 1,
                Classification.FACT, List.of("db"));
        var edited = edit(note.id(), key, change);
        assertEquals(1, edited.version());
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM knowledge_version", Integer.class));
        assertEquals(1, jdbc.queryForObject("""
                SELECT count(*) FROM audit_log WHERE action = 'UPDATE'
                AND before_state->'tags' = '[]'::jsonb AND after_state->>'classification' = 'FACT'
                AND after_state->'tags' = '["db"]'::jsonb
                """, Integer.class));
        assertEquals(1, jdbc.queryForObject("""
                SELECT count(*) FROM outbox_event WHERE event_type = 'KNOWLEDGE_METADATA_UPDATED'
                AND status = 'PENDING' AND payload->>'version' = '1'
                AND NOT (jsonb_exists(payload, 'tags') OR jsonb_exists(payload, 'classification'))
                """, Integer.class));
        update(note.id(), key, new UpdateNoteRequest(note.title(), change.content(), 1))
                .andExpect(status().isConflict());
        var both = new UpdateNoteRequest("Edited", "New", 1, Classification.DECISION, List.of("choice"));
        assertEquals(2, edit(note.id(), UUID.randomUUID(), both).version());
        assertEquals(edited, edit(note.id(), key, change));
        var historical = readVersion(note.id(), 1);
        assertEquals(note.title(), historical.title());
        assertEquals(Classification.DECISION, historical.classification());
        assertEquals(List.of("choice"), historical.tags());
        mvc.perform(put("/notes/{id}", note.id()).header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(APPLICATION_JSON).content("""
                        {"title":"Edited","content":"New","expectedVersion":2}
                        """)).andExpect(status().isOk());
        assertEquals(new GetNoteResponse(note.id(), "Edited", "New", 2, note.createdAt()), read(note.id()));
        assertEquals(4, jdbc.queryForObject("SELECT count(*) FROM outbox_event", Integer.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"tags\":[\" \"]", "\"tags\":[null]", "\"classification\":\"UNKNOWN\""})
    void invalidMetadataDoesNotClaimKey(String field) throws Exception {
        submit(key, "{\"title\":\"A\",\"content\":\"B\"," + field + "}").andExpect(status().isBadRequest());
        assertRowCounts(0);
    }

    @Test
    void concurrentMetadataEditsReplaceTheWholeSet() throws Exception {
        var note = create(key, BODY);
        var first = new UpdateNoteRequest(note.title(), "Flyway tracks migrations.", 1,
                Classification.FACT, List.of("a", "b"));
        var second = new UpdateNoteRequest(note.title(), first.content(), 1,
                Classification.PREFERENCE, List.of("c", "d"));
        var start = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return edit(note.id(), UUID.randomUUID(), first);
            });
            var b = pool.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return edit(note.id(), UUID.randomUUID(), second);
            });
            assertEquals(1, a.get(15, TimeUnit.SECONDS).version());
            assertEquals(1, b.get(15, TimeUnit.SECONDS).version());
        }
        var saved = read(note.id());
        assertTrue((saved.classification() == first.classification() && saved.tags().equals(first.tags()))
                || (saved.classification() == second.classification() && saved.tags().equals(second.tags())));
        assertEquals(3, jdbc.queryForObject("SELECT count(*) FROM audit_log", Integer.class));
    }

    @Test
    void metadataRollsBackWithFailedEventAndCanBeRetried() throws Exception {
        var note = create(key, BODY);
        var request = new UpdateNoteRequest(note.title(), "Flyway tracks migrations.", 1,
                Classification.FACT, List.of("sql"));
        jdbc.execute("ALTER TABLE outbox_event ADD CONSTRAINT test_failure CHECK (event_type = 'NOTE_CREATED')");
        try {
            assertThrows(DataIntegrityViolationException.class, () -> service.updateNote(note.id(), key, request));
            assertRowCounts(1);
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM tag", Integer.class));
            assertEquals(new GetNoteResponse(note.id(), note.title(), request.content(), 1, note.createdAt()),
                    read(note.id()));
        } finally {
            jdbc.execute("ALTER TABLE outbox_event DROP CONSTRAINT test_failure");
        }
        assertEquals(List.of("sql"), edit(note.id(), key, request).tags());
    }
}
