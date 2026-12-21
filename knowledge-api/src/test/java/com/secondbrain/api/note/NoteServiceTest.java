package com.secondbrain.api.note;

import com.secondbrain.api.note.dto.CreateNoteRequest;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class NoteServiceTest {

    @Test
    void hashesExactUtf8Content() {
        assertEquals("7b49b9e063bd91a4f9252b413261f5557b9c570aa61516989499f64a62dbcdd6",
                NoteService.contentHash("café\n"));
    }

    @Test
    void requestHashIncludesTitleContentAndTheirBoundary() {
        String hash = NoteService.requestHash(new CreateNoteRequest("ab", "c"));
        assertNotEquals(hash, NoteService.requestHash(new CreateNoteRequest("a", "bc")));
        assertNotEquals(hash, NoteService.requestHash(new CreateNoteRequest("ab", "c ")));
        assertNotEquals(hash, NoteService.requestHash(new CreateNoteRequest("AB", "c")));
    }
}
