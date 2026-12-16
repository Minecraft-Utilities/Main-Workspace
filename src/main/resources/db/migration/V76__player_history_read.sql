CREATE TABLE player_history_read (
	pid bigint PRIMARY KEY,
	skins jsonb NOT NULL,
	capes jsonb NOT NULL,
	names jsonb NOT NULL,
	batch bigint NOT NULL
);

CREATE TABLE event_read_snapshot (
	singleton boolean PRIMARY KEY DEFAULT true CHECK (singleton),
	batch bigint NOT NULL
);
