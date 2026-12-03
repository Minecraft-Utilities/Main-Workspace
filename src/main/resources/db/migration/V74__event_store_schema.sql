-- Event store cutover, schema half. The old tables stay in place and frozen until V75; a one-off
-- migrator fills the new ones during the maintenance window.

-- One transaction holds ACCESS EXCLUSIVE on players from the identity rewrite to the last index build.
SET LOCAL lock_timeout = 0;
SET LOCAL statement_timeout = 0;

-- The old counters are no longer maintained by the database.
DROP TRIGGER trg_players_skin_current_owners_insert ON players;
DROP TRIGGER trg_players_skin_current_owners_delete ON players;
DROP TRIGGER trg_players_skin_current_owners_update ON players;
DROP TRIGGER trg_players_cape_current_owners_insert ON players;
DROP TRIGGER trg_players_cape_current_owners_delete ON players;
DROP TRIGGER trg_players_cape_current_owners_update ON players;
DROP TRIGGER trg_skin_adoption_unique_owners ON player_skin_adoptions;
DROP TRIGGER trg_cape_adoption_unique_owners ON player_cape_adoptions;
DROP TRIGGER trg_player_monthly_views ON player_view_events;
DROP TRIGGER trg_player_name_change_counts ON username_change_events;

DROP FUNCTION fn_players_skin_current_owners_insert();
DROP FUNCTION fn_players_skin_current_owners_delete();
DROP FUNCTION fn_players_skin_current_owners_update();
DROP FUNCTION fn_players_cape_current_owners_insert();
DROP FUNCTION fn_players_cape_current_owners_delete();
DROP FUNCTION fn_players_cape_current_owners_update();
DROP FUNCTION fn_skin_adoption_unique_owners();
DROP FUNCTION fn_cape_adoption_unique_owners();
DROP FUNCTION fn_player_monthly_views();
DROP FUNCTION fn_player_name_change_counts();

-- The primary key moves off the UUID, so nothing may reference it any more.
ALTER TABLE player_skin_adoptions DROP CONSTRAINT player_skin_adoptions_player_id_fkey;
ALTER TABLE player_cape_adoptions DROP CONSTRAINT player_cape_adoptions_player_id_fkey;
ALTER TABLE username_change_events DROP CONSTRAINT fk_username_change_events_player_id;
ALTER TABLE player_view_events DROP CONSTRAINT fk_player_view_events_player_id;
ALTER TABLE player_name_change_counts DROP CONSTRAINT player_name_change_counts_player_id_fkey;

-- Adding the identity column rewrites the table once.
ALTER TABLE players ADD COLUMN pid BIGINT GENERATED ALWAYS AS IDENTITY;
ALTER TABLE players DROP CONSTRAINT players_pkey;
ALTER TABLE players RENAME COLUMN id TO uuid;
ALTER TABLE players ADD PRIMARY KEY (pid);
ALTER TABLE players ADD CONSTRAINT players_uuid_key UNIQUE (uuid);
ALTER TABLE players ALTER COLUMN username TYPE TEXT;

CREATE TABLE player_submissions (
    pid   BIGINT PRIMARY KEY,
    uuids BIGINT NOT NULL
);
CREATE INDEX idx_player_submissions_rank ON player_submissions (uuids DESC, pid);

INSERT INTO player_submissions (pid, uuids)
SELECT pid, submitted_uuids FROM players WHERE submitted_uuids > 0;

DROP INDEX idx_players_submitted_uuids_ranked;
ALTER TABLE players DROP COLUMN submitted_uuids;

-- first_seen_using_player_id stays for the migrator.
DROP INDEX idx_skins_unique_owners_id;
DROP INDEX idx_capes_unique_owners_id;
ALTER TABLE skins DROP COLUMN unique_owners;
ALTER TABLE capes DROP COLUMN unique_owners, DROP COLUMN current_owners;

-- Both names are taken by the new table's primary key and rank index.
ALTER TABLE player_monthly_views RENAME TO player_monthly_views_old;
ALTER INDEX player_monthly_views_pkey RENAME TO player_monthly_views_old_pkey;
ALTER INDEX idx_player_monthly_views_rank RENAME TO idx_player_monthly_views_old_rank;

CREATE TABLE player_view_ips (
    pid        BIGINT      NOT NULL,
    ip_hash    BYTEA       NOT NULL,
    counted_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (pid, ip_hash)
);
CREATE INDEX idx_player_view_ips_counted_at ON player_view_ips (counted_at);

CREATE TABLE player_monthly_views (
    pid   BIGINT  PRIMARY KEY,
    views INTEGER NOT NULL CHECK (views > 0)
);
CREATE INDEX idx_player_monthly_views_rank ON player_monthly_views (views DESC, pid);

CREATE TABLE refresh_hot (
    pid             BIGINT PRIMARY KEY,
    change_count    DOUBLE PRECISION NOT NULL,
    observed_days   DOUBLE PRECISION NOT NULL,
    last_updated    TIMESTAMPTZ      NOT NULL,
    next_refresh_at TIMESTAMPTZ      NOT NULL,
    viewed_until    TIMESTAMPTZ
);
CREATE INDEX idx_refresh_hot_due ON refresh_hot (next_refresh_at);

CREATE TABLE refresh_sweep (
    id         SMALLINT PRIMARY KEY CHECK (id = 1),
    cursor_pid BIGINT  NOT NULL,
    pass       INTEGER NOT NULL
);
INSERT INTO refresh_sweep (id, cursor_pid, pass) VALUES (1, 0, 1);

CREATE TABLE refresh_sweep_checkpoints (
    at         TIMESTAMPTZ PRIMARY KEY,
    pass       INTEGER NOT NULL,
    cursor_pid BIGINT  NOT NULL
);
CREATE INDEX idx_refresh_sweep_checkpoints_pass_at ON refresh_sweep_checkpoints (pass, at) INCLUDE (cursor_pid);

ANALYZE players;
