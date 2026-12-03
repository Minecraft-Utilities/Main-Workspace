-- Postgres-side checks; each row is: label, expected, actual, ok. The view window is the one the load used.
WITH
    run AS (SELECT started_at FROM migrator.run),
    source_views AS (
        SELECT v.player_id,
               CASE WHEN v.ip_address ~ '^[0-9a-f]{64}$' THEN decode(v.ip_address, 'hex')
                    ELSE sha256(convert_to(v.ip_address, 'UTF8')) END AS ip_hash
        FROM player_view_events v, run
        WHERE v.viewed_at > (run.started_at AT TIME ZONE 'UTC') - INTERVAL '30 days'
        GROUP BY 1, 2
    ),
    source_hot AS (
        SELECT s.player_id
        FROM player_refresh_state s
        WHERE s.change_count >= 0.5
        UNION
        SELECT s.player_id
        FROM player_refresh_state s
        WHERE s.player_id IN (SELECT player_id FROM source_views)
    )
SELECT label, expected_value::text, actual_value::text, (expected_value = actual_value)::int AS ok
FROM (VALUES
    ('monthly views: unique (player, ip) pairs', (SELECT count(*) FROM source_views), (SELECT count(*) FROM player_view_ips)),
    ('monthly views: sum of counters', (SELECT count(*) FROM source_views), (SELECT COALESCE(sum(views), 0) FROM player_monthly_views)),
    ('monthly views: counters differing from ip rows', 0::bigint, (
        SELECT count(*) FROM (SELECT pid, count(*) AS views FROM player_view_ips GROUP BY pid) ips
        FULL JOIN player_monthly_views counters USING (pid)
        WHERE ips.views IS DISTINCT FROM counters.views
    )),
    ('refresh_hot: rows', (SELECT count(*) FROM source_hot), (SELECT count(*) FROM refresh_hot)),
    ('refresh_hot: viewed rows', (SELECT count(DISTINCT player_id) FROM source_views), (SELECT count(*) FROM refresh_hot WHERE viewed_until IS NOT NULL)),
    ('refresh_sweep: rows at pass 1, cursor 0', 1::bigint, (SELECT count(*) FROM refresh_sweep WHERE id = 1 AND pass = 1 AND cursor_pid = 0)),
    ('refresh_sweep_checkpoints: rows', 0::bigint, (SELECT count(*) FROM refresh_sweep_checkpoints)),
    ('player_submissions: rows with no uuids', 0::bigint, (SELECT count(*) FROM player_submissions WHERE uuids <= 0))
) AS checks(label, expected_value, actual_value);
