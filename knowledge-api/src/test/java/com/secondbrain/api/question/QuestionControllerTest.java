package com.secondbrain.api.question;

import com.secondbrain.api.question.dto.QuestionRequest;
import com.secondbrain.api.question.dto.QuestionResponse;
import com.secondbrain.api.question.dto.QuestionVersionSummary;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:tc:postgresql:16:///questions_test",
        "spring.datasource.driver-class-name=org.testcontainers.jdbc.ContainerDatabaseDriver"
})
class QuestionControllerTest {

    private static final String PENDING = """
            {"question":"Where?", "classification":"DECISION", "tags":["travel","food","food"],
             "options":[{"optionText":"Rome","advantages":"Food"},{"optionText":"Paris"}]}
            """;
    private static final String ANSWER = """
            {"question":"Where?", "answer":"Paris", "expectedVersion":1, "rationale":"Closer",
             "classification":"DECISION", "tags":["food","travel"],
             "options":[{"optionText":"Paris"},{"optionText":"Rome","rejectionReason":"Too far"}]}
            """;

    @Autowired private JdbcTemplate jdbc;
    @Autowired private JsonMapper json;
    @Autowired private QuestionService service;
    private MockMvc mvc;
    private final UUID key = UUID.randomUUID();

    @BeforeEach
    void setup(@Autowired WebApplicationContext context) {
        assertEquals("jdbc:tc:postgresql:16:///questions_test", context.getEnvironment().getProperty("spring.datasource.url"));
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        jdbc.execute("TRUNCATE knowledge_item, tag, audit_log, outbox_event, idempotency_record CASCADE");
    }

    private ResultActions submit(UUID requestKey, String body) throws Exception {
        return mvc.perform(post("/questions").header("Idempotency-Key", requestKey.toString())
                .contentType(APPLICATION_JSON).content(body));
    }

    private ResultActions update(UUID id, UUID requestKey, String body) throws Exception {
        return mvc.perform(put("/questions/{id}", id).header("Idempotency-Key", requestKey.toString())
                .contentType(APPLICATION_JSON).content(body));
    }

    private QuestionResponse response(ResultActions result, int expected) throws Exception {
        return json.readValue(result.andExpect(status().is(expected)).andReturn().getResponse().getContentAsByteArray(),
                QuestionResponse.class);
    }

    private QuestionResponse create() throws Exception {
        return response(submit(key, PENDING), 201);
    }

    private QuestionResponse latest(UUID id) throws Exception {
        return response(mvc.perform(get("/questions/{id}", id)), 200);
    }

    private void assertCounts(int versions, int changes, int requests) {
        assertEquals(versions, jdbc.queryForObject("SELECT count(*) FROM knowledge_version", Integer.class));
        assertEquals(versions, jdbc.queryForObject("SELECT count(*) FROM question_version", Integer.class));
        assertEquals(changes, jdbc.queryForObject("SELECT count(*) FROM audit_log", Integer.class));
        assertEquals(changes, jdbc.queryForObject("SELECT count(*) FROM outbox_event", Integer.class));
        assertEquals(requests, jdbc.queryForObject("SELECT count(*) FROM idempotency_record", Integer.class));
    }

    @Test
    void readsLegacyOptionNamesAndReturnsOnlyOptionText() throws Exception {
        String legacy = """
                {"question":"Where?", "options":[{"name":"Rome"}]}
                """;
        var created = response(submit(key, legacy), 201);
        assertEquals("Rome", created.options().getFirst().optionText());
        var result = mvc.perform(get("/questions/{id}", created.id())).andExpect(status().isOk()).andReturn();
        var option = json.readTree(result.getResponse().getContentAsByteArray()).at("/options/0");
        assertEquals("Rome", option.get("optionText").asString());
        assertFalse(option.has("name"));
        assertEquals(created, response(submit(key, legacy.replace("name", "optionText")), 201));
        assertCounts(1, 1, 1);
    }

    @Test
    void completesQuestionAndPreservesEarlierReasoningAndThinEvents() throws Exception {
        var first = create();
        assertEquals("PENDING", first.status());
        assertEquals(List.of("food", "travel"), first.tags());
        assertEquals("DECISION", first.classification().name());
        assertEquals(first, response(submit(key, PENDING), 201));
        submit(key, PENDING.replace("food", "hotel")).andExpect(status().isConflict());
        var second = response(update(first.id(), key, ANSWER), 200);
        assertEquals(2, second.version());
        assertEquals("COMPLETED", second.status());
        assertEquals(first.tags(), second.tags());
        assertEquals(first.classification(), second.classification());
        assertEquals(second, latest(first.id()));
        assertEquals("Too far", second.options().get(1).rejectionReason());
        assertEquals(first, response(mvc.perform(get("/questions/{id}/versions/1", first.id())), 200));
        var history = mvc.perform(get("/questions/{id}/versions", first.id())).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        var versions = json.readValue(history, QuestionVersionSummary[].class);
        assertEquals(2, versions.length);
        assertEquals(2, versions[0].version());
        assertEquals("PENDING", versions[1].status());
        assertCounts(2, 2, 2);
        assertEquals(2, jdbc.queryForObject("""
                SELECT count(*) FROM outbox_event
                WHERE event_type IN ('QUESTION_CREATED','QUESTION_UPDATED') AND status = 'PENDING'
                  AND payload->>'knowledgeItemId' = ? AND payload->>'eventId' = id::text
                  AND payload->>'eventType' = event_type
                  AND NOT jsonb_exists(payload, 'question') AND NOT jsonb_exists(payload, 'options')
                """, Integer.class, first.id().toString()));
    }

    @Test
    void ignoresOrderingAndAuditsMetadataWithoutNewVersions() throws Exception {
        var first = create();
        String reordered = """
                {"question":"Where?", "expectedVersion":1, "tags":["food","travel"], "classification":"DECISION",
                 "options":[{"optionText":"Paris"},{"optionText":"Rome","advantages":"Food"}]}
                """;
        assertEquals(first, response(update(first.id(), key, reordered), 200));
        assertCounts(1, 1, 2);
        String clear = """
                {"question":"Where?", "expectedVersion":1,
                 "options":[{"optionText":"Paris"},{"optionText":"Rome","advantages":"Food"}]}
                """;
        UUID clearKey = UUID.randomUUID();
        var changed = response(update(first.id(), clearKey, clear), 200);
        String explicit = """
                {"question":"Where?", "expectedVersion":1, "classification":null, "tags":[],
                 "options":[{"optionText":"Paris"},{"optionText":"Rome","advantages":"Food"}]}
                """;
        assertEquals(changed, response(update(first.id(), clearKey, explicit), 200));
        assertNull(changed.classification());
        assertTrue(changed.tags().isEmpty());
        assertEquals(first.versionCreatedAt(), changed.versionCreatedAt());
        assertEquals(changed, latest(first.id()));
        assertEquals(first, response(update(first.id(), key, reordered), 200));
        assertCounts(1, 2, 3);
        assertEquals(1, jdbc.queryForObject("""
                SELECT count(*) FROM outbox_event WHERE event_type = 'KNOWLEDGE_METADATA_UPDATED'
                AND payload->>'version' = '1'
                """, Integer.class));
    }

    @Test
    void updatesBothTogetherAndReplaysAfterLaterChanges() throws Exception {
        var first = create();
        String both = """
                {"question":"Where?", "answer":"Home", "classification":"PREFERENCE",
                 "tags":["local"], "expectedVersion":1, "rationale":"Quiet"}
                """;
        var second = response(update(first.id(), key, both), 200);
        assertEquals(List.of("local"), second.tags());
        assertEquals("PREFERENCE", second.classification().name());
        var third = response(update(first.id(), UUID.randomUUID(), both.replace(":1", ":2")
                .replace("Quiet", "Comfortable")), 200);
        assertEquals(3, third.version());
        assertEquals(second, response(update(first.id(), key, both), 200));
        update(first.id(), key, ANSWER).andExpect(status().isConflict());
        update(first.id(), UUID.randomUUID(), ANSWER).andExpect(status().isConflict());
        assertEquals(third, latest(first.id()));
        assertCounts(3, 3, 3);
    }

    @Test
    void acceptsFactsWithoutOptionsAndRejectsMissingOrInvalidInputs() throws Exception {
        String fact = """
                {"question":"Blood group?", "answer":"B+", "classification":"FACT"}
                """;
        var item = response(submit(key, fact), 201);
        assertTrue(item.options().isEmpty());
        assertEquals("COMPLETED", item.status());
        mvc.perform(post("/questions").contentType(APPLICATION_JSON).content(fact)).andExpect(status().isBadRequest());
        update(item.id(), key, fact).andExpect(status().isBadRequest());
        update(UUID.randomUUID(), key, ANSWER).andExpect(status().isNotFound());
        mvc.perform(get("/questions/{id}/versions/0", item.id())).andExpect(status().isBadRequest());
        mvc.perform(get("/questions/{id}/versions/2", item.id())).andExpect(status().isNotFound());
        mvc.perform(get("/questions/{id}/versions", UUID.randomUUID())).andExpect(status().isNotFound());
        mvc.perform(get("/notes/{id}", item.id())).andExpect(status().isNotFound());
        assertCounts(1, 1, 1);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"question\":\" \"}",
            "{\"question\":\"Q\",\"answer\":\" \"}",
            "{\"question\":\"Q\",\"options\":[null]}",
            "{\"question\":\"Q\",\"options\":[{\"optionText\":\"\"}]}",
            "{\"question\":\"Q\",\"options\":[{\"optionText\":\"A\"},{\"optionText\":\"A\"}]}",
            "{\"question\":\"Q\",\"answer\":\"B\",\"options\":[{\"optionText\":\"A\"}]}",
            "{\"question\":\"Q\",\"classification\":\"INVALID\"}",
            "{\"question\":\"Q\",\"tags\":[\" \"]}"
    })
    void invalidInputNeverClaimsKey(String body) throws Exception {
        submit(key, body).andExpect(status().isBadRequest());
        assertCounts(0, 0, 0);
    }

    @Test
    void failureAtOutboxRollsBackBothMetadataAndVersion() throws Exception {
        var first = create();
        String both = ANSWER.replace("DECISION", "PREFERENCE").replace("travel", "new");
        jdbc.execute("ALTER TABLE outbox_event ADD CONSTRAINT test_failure CHECK (event_type <> 'QUESTION_UPDATED')");
        try {
            var input = json.readValue(both, QuestionRequest.class);
            assertThrows(DataIntegrityViolationException.class, () -> service.update(first.id(), key, input));
            assertEquals(first, latest(first.id()));
            assertCounts(1, 1, 1);
        } finally {
            jdbc.execute("ALTER TABLE outbox_event DROP CONSTRAINT test_failure");
        }
        assertEquals(2, response(update(first.id(), key, both), 200).version());
    }

    @Test
    void simultaneousCreatesWithReorderedOptionsAndTagsReplayOneResponse() throws Exception {
        var start = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return create();
            });
            var b = pool.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return response(submit(key, """
                        {"question":"Where?", "classification":"DECISION", "tags":["food","travel"],
                         "options":[{"optionText":"Paris"},{"optionText":"Rome","advantages":"Food"}]}
                        """), 201);
            });
            assertEquals(a.get(15, TimeUnit.SECONDS), b.get(15, TimeUnit.SECONDS));
        }
        assertCounts(1, 1, 1);
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM knowledge_tag", Integer.class));
    }

    @Test
    void concurrentMetadataReplacementsLeaveOneCompleteRequest() throws Exception {
        var first = response(submit(key, """
                {"question":"Q", "answer":"A"}
                """), 201);
        var start = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return response(update(first.id(), UUID.randomUUID(), """
                        {"question":"Q", "answer":"A", "expectedVersion":1, "tags":["topic"]}
                        """), 200);
            });
            var b = pool.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return response(update(first.id(), UUID.randomUUID(), """
                        {"question":"Q", "answer":"A", "expectedVersion":1, "classification":"FACT"}
                        """), 200);
            });
            a.get(15, TimeUnit.SECONDS);
            b.get(15, TimeUnit.SECONDS);
        }
        var current = latest(first.id());
        if (current.classification() == null) {
            assertEquals(List.of("topic"), current.tags());
        } else {
            assertEquals("FACT", current.classification().name());
            assertTrue(current.tags().isEmpty());
        }
        assertEquals(1, current.version());
        assertCounts(1, 3, 3);
    }

    @Test
    void concurrentEditsAllowOnlyOneWriterForTheExpectedVersion() throws Exception {
        var first = create();
        var start = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<Integer> edit = () -> {
                start.await(10, TimeUnit.SECONDS);
                return update(first.id(), UUID.randomUUID(), ANSWER).andReturn().getResponse().getStatus();
            };
            var a = pool.submit(edit);
            var b = pool.submit(edit);
            assertEquals(Set.of(200, 409), Set.of(a.get(15, TimeUnit.SECONDS), b.get(15, TimeUnit.SECONDS)));
        }
        assertCounts(2, 2, 2);
    }
}
