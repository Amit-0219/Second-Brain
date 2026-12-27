package com.secondbrain.api.knowledge;

import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

import java.util.UUID;

import static com.secondbrain.api.jooq.Tables.IDEMPOTENCY_RECORD;
import static org.jooq.impl.DSL.currentOffsetDateTime;

@Repository
public class IdempotencyRepository {

    private final DSLContext dsl;
    private final JsonMapper json;

    public IdempotencyRepository(DSLContext dsl, JsonMapper json) {
        this.dsl = dsl;
        this.json = json;
    }

    public boolean claim(String operation, UUID key, String requestHash, WriteResult<?> result) {
        return dsl.insertInto(IDEMPOTENCY_RECORD)
                .set(IDEMPOTENCY_RECORD.OPERATION, operation)
                .set(IDEMPOTENCY_RECORD.IDEMPOTENCY_KEY, key)
                .set(IDEMPOTENCY_RECORD.REQUEST_HASH, requestHash)
                .set(IDEMPOTENCY_RECORD.RESPONSE_STATUS, result.status())
                .set(IDEMPOTENCY_RECORD.RESPONSE_BODY, JSONB.valueOf(json.writeValueAsString(result.body())))
                .set(IDEMPOTENCY_RECORD.CREATED_AT, currentOffsetDateTime())
                .onConflict(IDEMPOTENCY_RECORD.OPERATION, IDEMPOTENCY_RECORD.IDEMPOTENCY_KEY)
                .doNothing()
                .execute() == 1;
    }

    public <T> StoredWrite<T> find(String operation, UUID key, Class<T> bodyType) {
        var row = dsl.select(IDEMPOTENCY_RECORD.REQUEST_HASH, IDEMPOTENCY_RECORD.RESPONSE_STATUS,
                        IDEMPOTENCY_RECORD.RESPONSE_BODY)
                .from(IDEMPOTENCY_RECORD)
                .where(IDEMPOTENCY_RECORD.OPERATION.eq(operation))
                .and(IDEMPOTENCY_RECORD.IDEMPOTENCY_KEY.eq(key))
                .fetchSingle();
        T body = json.readValue(row.get(IDEMPOTENCY_RECORD.RESPONSE_BODY).data(), bodyType);
        return new StoredWrite<>(row.get(IDEMPOTENCY_RECORD.REQUEST_HASH),
                new WriteResult<>(row.get(IDEMPOTENCY_RECORD.RESPONSE_STATUS), body));
    }

    public record WriteResult<T>(int status, T body) {}

    public record StoredWrite<T>(String requestHash, WriteResult<T> result) {}
}
