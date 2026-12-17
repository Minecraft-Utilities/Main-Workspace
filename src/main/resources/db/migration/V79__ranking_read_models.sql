CREATE INDEX cosmetic_read_owners_idx ON cosmetic_read (kind, unique_owners DESC, id);
CREATE INDEX cosmetic_read_first_at_idx ON cosmetic_read (kind, first_at DESC, id) WHERE first_at IS NOT NULL;

CREATE TABLE player_name_change_counts (
	pid bigint PRIMARY KEY,
	changes bigint NOT NULL CHECK (changes > 0)
);
CREATE INDEX player_name_change_counts_changes_idx ON player_name_change_counts (changes DESC, pid);

-- Counting changes per player with GROUP BY over player_name_log would scan every name row on each ranking refresh.
-- The first name of a player is the creation, so only a name with an earlier row counts as a change.
CREATE FUNCTION count_player_name_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
	IF EXISTS (SELECT 1 FROM player_name_log WHERE pid = NEW.pid AND id < NEW.id) THEN
		INSERT INTO player_name_change_counts (pid, changes) VALUES (NEW.pid, 1)
		ON CONFLICT (pid) DO UPDATE SET changes = player_name_change_counts.changes + 1;
	END IF;
	RETURN NEW;
END;
$$;

CREATE TRIGGER player_name_log_change_count AFTER INSERT ON player_name_log
	FOR EACH ROW EXECUTE FUNCTION count_player_name_change();

INSERT INTO player_name_change_counts (pid, changes)
SELECT pid, count(*) - 1 FROM player_name_log GROUP BY pid HAVING count(*) > 1;
