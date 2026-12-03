-- Postgres half of the backfill, run with psql --single-transaction so a failure leaves nothing behind.
-- The 30-day window is anchored to the transaction start and recorded in migrator.run, so verification
-- recomputes the same window instead of drifting by the minutes the migrator takes.
CREATE SCHEMA IF NOT EXISTS migrator;
DROP TABLE IF EXISTS migrator.run;
CREATE UNLOGGED TABLE migrator.run AS SELECT now() AS started_at;

\ir 00-postgres-session.sql
ANALYZE players;

-- One pass over the wide players heap; every uuid to pid join here and in step 20, and the current owner counts,
-- read this narrow copy instead. Step 20 drops it.
DROP TABLE IF EXISTS migrator.pids;
CREATE UNLOGGED TABLE migrator.pids AS
SELECT uuid, pid, skin_id, cape_id FROM players;
ANALYZE migrator.pids;

-- The old table stored the salted SHA-256 as hex text; the new one keeps the raw 32 bytes. A row that is not a
-- 64-digit hex digest (recorded before IPs were hashed) is hashed as-is, which keeps the player's count right
-- even though a returning visitor can never match it.
INSERT INTO player_view_ips (pid, ip_hash, counted_at)
SELECT views.pid, views.ip_hash, max(views.viewed_at)
FROM (
    SELECT p.pid,
           CASE WHEN v.ip_address ~ '^[0-9a-f]{64}$' THEN decode(v.ip_address, 'hex')
                ELSE sha256(convert_to(v.ip_address, 'UTF8')) END AS ip_hash,
           v.viewed_at AT TIME ZONE 'UTC' AS viewed_at
    FROM player_view_events v
    JOIN migrator.pids p ON p.uuid = v.player_id
    WHERE v.viewed_at > (now() AT TIME ZONE 'UTC') - INTERVAL '30 days'
) views
GROUP BY views.pid, views.ip_hash;

INSERT INTO player_monthly_views (pid, views)
SELECT pid, count(*) FROM player_view_ips GROUP BY pid;

-- The literal matches PlayerRefreshSchedule.HOT_CHANGE_THRESHOLD so the partial index on the old table applies.
INSERT INTO refresh_hot (pid, change_count, observed_days, last_updated, next_refresh_at, viewed_until)
SELECT p.pid, s.change_count, s.observed_days, s.last_updated, s.next_refresh_at, v.viewed_until
FROM player_refresh_state s
JOIN migrator.pids p ON p.uuid = s.player_id
LEFT JOIN (
    SELECT pid, max(counted_at) + INTERVAL '30 days' AS viewed_until FROM player_view_ips GROUP BY pid
) v ON v.pid = p.pid
WHERE s.change_count >= 0.5;

INSERT INTO refresh_hot (pid, change_count, observed_days, last_updated, next_refresh_at, viewed_until)
SELECT p.pid, s.change_count, s.observed_days, s.last_updated, s.next_refresh_at, v.viewed_until
FROM (
    SELECT pid, max(counted_at) + INTERVAL '30 days' AS viewed_until FROM player_view_ips GROUP BY pid
) v
JOIN migrator.pids p ON p.pid = v.pid
JOIN player_refresh_state s ON s.player_id = p.uuid
ON CONFLICT (pid) DO NOTHING;

INSERT INTO refresh_sweep (id, cursor_pid, pass) VALUES (1, 0, 1)
ON CONFLICT (id) DO UPDATE SET cursor_pid = 0, pass = 1;
