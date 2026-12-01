-- The players list reads the top N of a ranked column, so each one needs an index that yields rows already
-- in rank order, with the player id as tie-break so pages are stable.

-- Monthly views: the table only holds viewed players, so a full index on it stays small.
CREATE INDEX idx_player_monthly_views_rank ON player_monthly_views (views DESC, player_id);

-- Name changes: counting them per player on read would scan every event, so the count lives in its own table
-- holding only players that have at least one real change (previous_username IS NOT NULL; the first-seen row has none).
CREATE TABLE player_name_change_counts (
    player_id UUID    NOT NULL PRIMARY KEY REFERENCES players (id) ON DELETE CASCADE,
    changes   INTEGER NOT NULL
);

INSERT INTO player_name_change_counts (player_id, changes)
SELECT player_id, COUNT(*)
FROM username_change_events
WHERE previous_username IS NOT NULL
GROUP BY player_id;

CREATE INDEX idx_player_name_change_counts_rank ON player_name_change_counts (changes DESC, player_id);

CREATE OR REPLACE FUNCTION fn_player_name_change_counts()
    RETURNS trigger AS $$
BEGIN
    INSERT INTO player_name_change_counts (player_id, changes) VALUES (NEW.player_id, 1)
    ON CONFLICT (player_id) DO UPDATE SET changes = player_name_change_counts.changes + 1;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_player_name_change_counts
    AFTER INSERT ON username_change_events
    FOR EACH ROW
    WHEN (NEW.previous_username IS NOT NULL)
EXECUTE FUNCTION fn_player_name_change_counts();

-- Submitted uuids: most of the 66M players have 0, so the ranking index only covers the ones above it.
-- Queries must repeat the literal "submitted_uuids > 0" for the planner to use it.
CREATE INDEX idx_players_submitted_uuids_ranked ON players (submitted_uuids DESC, id) WHERE submitted_uuids > 0;
DROP INDEX idx_players_submitted_uuids;

ANALYZE player_monthly_views;
ANALYZE player_name_change_counts;
