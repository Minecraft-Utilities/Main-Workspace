-- The name model is now one model shared by every length instead of one per length. Its costs
-- differ from the per-length models, so the saved sweep cursors (cost bands and last names) are
-- positions in rankings that no longer exist. Both tables are recreated empty: the shared model
-- trains on the next sweep and every length restarts from its most likely name.
DROP TABLE name_model_progress;
DROP TABLE name_model;

CREATE TABLE name_model (
    id         SMALLINT    PRIMARY KEY CHECK (id = 1),
    model      BYTEA       NOT NULL,
    trained_on BIGINT      NOT NULL,
    trained_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Deleting the model row also drops every cursor, which restarts all lengths against a retrained model.
CREATE TABLE name_model_progress (
    length    SMALLINT PRIMARY KEY,
    model_id  SMALLINT NOT NULL DEFAULT 1 REFERENCES name_model (id) ON DELETE CASCADE,
    cost      INTEGER  NOT NULL,
    last_name TEXT,
    consumed  BIGINT   NOT NULL DEFAULT 0,
    passes    INTEGER  NOT NULL DEFAULT 0
);
