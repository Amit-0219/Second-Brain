package com.secondbrain.api.note;

import com.secondbrain.api.note.dto.CreateNoteRequest;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class NoteServiceTest {

    @Test
    void requestHashIncludesTitleContentAndTheirBoundary() {
        String requestHash = NoteService.requestHash(new CreateNoteRequest("ab", "c"));
        assertEquals("3dc693fb05f87048570cb494badaae90fe011e14b93ac478d40d02462b39b9b3", requestHash);
        assertNotEquals(requestHash, NoteService.requestHash(new CreateNoteRequest("a", "bc")));
        assertNotEquals(requestHash, NoteService.requestHash(new CreateNoteRequest("ab", "c ")));
        assertNotEquals(requestHash, NoteService.requestHash(new CreateNoteRequest("AB", "c")));
    }
}
