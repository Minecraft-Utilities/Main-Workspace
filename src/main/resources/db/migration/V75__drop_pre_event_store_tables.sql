-- The event store migrator verified ClickHouse against these on 2026-12-03; nothing reads them since.
DROP TABLE IF EXISTS player_skin_adoptions;
DROP TABLE IF EXISTS player_cape_adoptions;
DROP TABLE IF EXISTS skin_current_owners;
DROP TABLE IF EXISTS username_change_events;
DROP TABLE IF EXISTS player_name_change_counts;
DROP TABLE IF EXISTS player_refresh_state;
DROP TABLE IF EXISTS skin_trending;
DROP TABLE IF EXISTS counter_deltas;
DROP TABLE IF EXISTS player_view_events;
DROP TABLE IF EXISTS player_monthly_views_old;

DROP SEQUENCE IF EXISTS username_change_events_seq;
DROP TYPE IF EXISTS owner_counter;

ALTER TABLE skins DROP COLUMN IF EXISTS first_seen_using_player_id;
ALTER TABLE capes DROP COLUMN IF EXISTS first_seen_using_player_id;
DROP INDEX IF EXISTS idx_skins_first_seen;
