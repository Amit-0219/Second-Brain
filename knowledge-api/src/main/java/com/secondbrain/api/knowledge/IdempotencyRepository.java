package com.secondbrain.api.knowledge;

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

    public boolean claim(String operation, UUID key, String requestHash, WriteResult<?> result) {
        return jdbc.update("""
                INSERT INTO idempotency_record
                    (operation, idempotency_key, request_hash, response_status, response_body, created_at)
                VALUES (?, ?, ?, ?, CAST(? AS jsonb), CURRENT_TIMESTAMP)
                ON CONFLICT (operation, idempotency_key) DO NOTHING
                """, operation, key, requestHash, result.status(), json.writeValueAsString(result.body())) == 1;
    }

    public <T> StoredWrite<T> find(String operation, UUID key, Class<T> bodyType) {
        return jdbc.queryForObject("""
                SELECT request_hash, response_status, response_body
                FROM idempotency_record
                WHERE operation = ? AND idempotency_key = ?
                """, (rs, row) -> new StoredWrite<>(rs.getString("request_hash"),
                new WriteResult<>(rs.getInt("response_status"),
                        json.readValue(rs.getString("response_body"), bodyType))), operation, key);
    }

    public record WriteResult<T>(int status, T body) {}

    public record StoredWrite<T>(String requestHash, WriteResult<T> result) {}
}
