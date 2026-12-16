CREATE TABLE cosmetic_read (
	kind smallint NOT NULL,
	id bigint NOT NULL,
	unique_owners bigint NOT NULL,
	current_owners bigint NOT NULL,
	first_pid bigint,
	first_at timestamptz,
	batch bigint NOT NULL,
	PRIMARY KEY (kind, id),
	CHECK ((first_pid IS NULL) = (first_at IS NULL))
);

DELETE FROM event_read_snapshot;
