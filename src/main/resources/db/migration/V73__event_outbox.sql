CREATE TABLE event_outbox (
    id      BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    pid     BIGINT      NOT NULL,
    kind    SMALLINT    NOT NULL,
    payload JSONB       NOT NULL,
    at      TIMESTAMPTZ NOT NULL,
    batch   BIGINT
) WITH (autovacuum_vacuum_scale_factor = 0, autovacuum_vacuum_threshold = 1000);

CREATE INDEX idx_event_outbox_batch ON event_outbox (batch) WHERE batch IS NOT NULL;

CREATE SEQUENCE event_relay_batch_seq;
