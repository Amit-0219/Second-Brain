package com.secondbrain.api.knowledge.hashing;

import com.fasterxml.jackson.annotation.JsonAlias;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

public final class ContentHashes {

    private ContentHashes() {}

    public static String note(String title, String content) {
        return fields(title, content);
    }

    public record QuestionOption(
            @JsonAlias("name") String optionText,
            String advantages,
            String disadvantages,
            String rejectionReason
    ) {}

    public static String question(String question, String answer, String rationale, List<QuestionOption> options) {
        var digest = Sha256.newDigest();
        Sha256.field(digest, question);
        Sha256.field(digest, answer);
        Sha256.field(digest, rationale);
        // Sorting complete option hashes also handles duplicate option texts without changing the caller's list.
        options.stream()
                .map(o -> fields(o.optionText(), o.advantages(), o.disadvantages(), o.rejectionReason()))
                .sorted()
                .forEachOrdered(optionHash -> Sha256.field(digest, optionHash));
        return Sha256.hex(digest);
    }

    // The caller owns the stream. File storage and derived text are independent of version identity.
    public static String document(InputStream file, String filename, String mimeType) throws IOException {
        return fields(Sha256.checksum(file), filename, mimeType);
    }

    private static String fields(String... values) {
        var digest = Sha256.newDigest();
        for (String value : values) {
            Sha256.field(digest, value);
        }
        return Sha256.hex(digest);
    }
}
