CREATE TABLE idempotency_record (
    operation VARCHAR NOT NULL,
    idempotency_key UUID NOT NULL,
    request_hash VARCHAR NOT NULL,
    response_status INT NOT NULL,
    response_body JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (operation, idempotency_key)
);
