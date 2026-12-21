package com.secondbrain.api.note;

import com.secondbrain.api.note.dto.NoteWriteResponse;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

import java.util.UUID;

@Repository
public class IdempotencyRepository {

    private final JdbcTemplate jdbc;
    private final JsonMapper json;

    public IdempotencyRepository(JdbcTemplate jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public boolean claim(String operation, UUID key, String hash, NoteService.WriteResult result) {
        return jdbc.update("""
                INSERT INTO idempotency_record
                    (operation, idempotency_key, request_hash, response_status, response_body, created_at)
                VALUES (?, ?, ?, ?, CAST(? AS jsonb), CURRENT_TIMESTAMP)
                ON CONFLICT (operation, idempotency_key) DO NOTHING
                """, operation, key, hash, result.status(), json.writeValueAsString(result.body())) == 1;
    }

    public StoredWrite find(String operation, UUID key) {
        return jdbc.queryForObject("""
                SELECT request_hash, response_status, response_body
                FROM idempotency_record
                WHERE operation = ? AND idempotency_key = ?
                """, (rs, row) -> new StoredWrite(rs.getString("request_hash"),
                new NoteService.WriteResult(rs.getInt("response_status"),
                        json.readValue(rs.getString("response_body"), NoteWriteResponse.class))), operation, key);
    }

    public record StoredWrite(String requestHash, NoteService.WriteResult result) {}
}
