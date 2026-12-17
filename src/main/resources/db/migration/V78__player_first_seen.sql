CREATE TABLE player_skin_first (
	pid bigint NOT NULL,
	skin_id bigint NOT NULL,
	first_at timestamptz NOT NULL,
	PRIMARY KEY (pid, skin_id)
);
CREATE INDEX player_skin_first_skin_first_idx ON player_skin_first (skin_id, first_at, pid);

CREATE TABLE player_cape_first (
	pid bigint NOT NULL,
	cape_id bigint NOT NULL,
	first_at timestamptz NOT NULL,
	PRIMARY KEY (pid, cape_id)
);
CREATE INDEX player_cape_first_cape_first_idx ON player_cape_first (cape_id, first_at, pid);

CREATE TABLE player_name_log (
	id bigserial PRIMARY KEY,
	pid bigint NOT NULL,
	name text NOT NULL,
	at timestamptz NOT NULL
);
CREATE INDEX player_name_log_pid_at_idx ON player_name_log (pid, at, id);

CREATE TABLE skin_equip_log (
	skin_id bigint NOT NULL,
	pid bigint NOT NULL,
	at timestamptz NOT NULL
);
CREATE INDEX skin_equip_log_at_idx ON skin_equip_log (at);
CREATE INDEX skin_equip_log_skin_at_idx ON skin_equip_log (skin_id, at);

CREATE TABLE stats_minutely (
	minute timestamptz PRIMARY KEY,
	players bigint NOT NULL DEFAULT 0,
	skins bigint NOT NULL DEFAULT 0,
	capes bigint NOT NULL DEFAULT 0,
	name_changes bigint NOT NULL DEFAULT 0
);

CREATE TABLE stats_totals (
	id smallint PRIMARY KEY CHECK (id = 1),
	players bigint NOT NULL,
	skins bigint NOT NULL,
	capes bigint NOT NULL,
	name_changes bigint NOT NULL
);
INSERT INTO stats_totals (id, players, skins, capes, name_changes) VALUES (1, 0, 0, 0, 0);

-- The first-seen path writes cosmetic_read without a relay batch. The ClickHouse batch guard
-- still reads the column, so it stays and defaults to 0 for rows written here.
ALTER TABLE cosmetic_read ALTER COLUMN batch SET DEFAULT 0;
