-- The ClickHouse event pipeline and its Postgres outbox and read copies are retired; nothing reads these anymore.
DROP TABLE IF EXISTS event_outbox;
DROP SEQUENCE IF EXISTS event_relay_batch_seq;
DROP TABLE IF EXISTS event_read_snapshot;
DROP TABLE IF EXISTS player_history_read;
ALTER TABLE cosmetic_read DROP COLUMN IF EXISTS batch;
