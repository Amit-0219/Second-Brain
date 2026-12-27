package com.secondbrain.api.note;

import com.secondbrain.api.knowledge.KnowledgeMetadataService.Metadata;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class NoteServiceTest {

    @Test
    void requestHashIncludesTitleContentAndTheirBoundary() {
        var empty = new Metadata(null, List.of());
        String requestHash = NoteService.requestHash("ab", "c", empty);
        assertEquals("3dc693fb05f87048570cb494badaae90fe011e14b93ac478d40d02462b39b9b3", requestHash);
        assertNotEquals(requestHash, NoteService.requestHash("a", "bc", empty));
        assertNotEquals(requestHash, NoteService.requestHash("ab", "c ", empty));
        assertNotEquals(requestHash, NoteService.requestHash("AB", "c", empty));
    }
}
