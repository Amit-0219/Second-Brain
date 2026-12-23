package com.secondbrain.api.knowledge.hashing;

import com.secondbrain.api.knowledge.hashing.ContentHashes.QuestionOption;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class ContentHashesTest {

    @Test
    void noteIncludesTitleAndExactContent() {
        String hash = ContentHashes.note("a", "bc");
        assertNotEquals(hash, ContentHashes.note("ab", "c"));
        assertNotEquals(hash, ContentHashes.note("A", "bc"));
        assertNotEquals(hash, ContentHashes.note("a", "bc\n"));
    }

    @Test
    void questionIgnoresOrderingButPreservesAllOptionsAndNullableFields() {
        var first = new QuestionOption("B", null, "Downtime", "Unreliable");
        var second = new QuestionOption("B", "Cheap", null, null);
        var options = List.of(first, second);
        String hash = ContentHashes.question("Provider?", "A", null, options);
        assertEquals(hash, ContentHashes.question("Provider?", "A", null, List.of(second, first)));
        assertNotEquals(hash, ContentHashes.question("Provider?", "A", "", options));
        assertNotEquals(hash, ContentHashes.question("Provider?", "B", null, options));
        assertNotEquals(hash, ContentHashes.question("Provider?", "A", null, List.of(first)));
        assertNotEquals(hash, ContentHashes.question("Provider?", "A", null, List.of(first, second, second)));
        var revised = new QuestionOption("B", null, "Downtime", "Cost");
        assertNotEquals(hash, ContentHashes.question("Provider?", "A", null, List.of(revised, second)));
    }

    @Test
    void documentIncludesBytesFilenameAndMimeType() throws IOException {
        byte[] data = {0, -1, 2};
        String hash = ContentHashes.document(new ByteArrayInputStream(data), "a.pdf", "application/pdf");
        assertEquals(hash, ContentHashes.document(new ByteArrayInputStream(data), "a.pdf", "application/pdf"));
        assertNotEquals(hash, ContentHashes.document(new ByteArrayInputStream(data), "b.pdf", "application/pdf"));
        assertNotEquals(hash, ContentHashes.document(new ByteArrayInputStream(data), "a.pdf", "text/plain"));
        assertNotEquals(hash, ContentHashes.document(new ByteArrayInputStream(new byte[0]), "a.pdf", "application/pdf"));
    }
}
