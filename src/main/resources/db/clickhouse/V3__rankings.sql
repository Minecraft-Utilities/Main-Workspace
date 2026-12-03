CREATE TABLE IF NOT EXISTS vanilla_skins (
    id UInt64
) ENGINE = ReplacingMergeTree
ORDER BY id;

CREATE TABLE IF NOT EXISTS skin_ranking (
    rank UInt32,
    id UInt64,
    value Int64,
    PROJECTION by_id (SELECT * ORDER BY id)
) ENGINE = MergeTree
ORDER BY rank;

CREATE MATERIALIZED VIEW IF NOT EXISTS skin_ranking_refresh
REFRESH EVERY 1 MINUTE
TO skin_ranking
AS SELECT toUInt32(row_number() OVER (ORDER BY value DESC, id)) AS rank, id, value
FROM (
    SELECT id, toInt64(sum(unique_owners)) AS value FROM skin_totals GROUP BY id HAVING value > 1
);

CREATE TABLE IF NOT EXISTS cape_ranking (
    rank UInt32,
    id UInt64,
    value Int64,
    PROJECTION by_id (SELECT * ORDER BY id)
) ENGINE = MergeTree
ORDER BY rank;

CREATE MATERIALIZED VIEW IF NOT EXISTS cape_ranking_refresh
REFRESH EVERY 1 MINUTE
TO cape_ranking
AS SELECT toUInt32(row_number() OVER (ORDER BY value DESC, id)) AS rank, id, value
FROM (
    SELECT id, toInt64(sum(unique_owners)) AS value FROM cape_totals GROUP BY id
);

CREATE TABLE IF NOT EXISTS latest_skin_ranking (
    rank UInt32,
    id UInt64,
    value Int64,
    PROJECTION by_id (SELECT * ORDER BY id)
) ENGINE = MergeTree
ORDER BY rank;

CREATE MATERIALIZED VIEW IF NOT EXISTS latest_skin_ranking_refresh
REFRESH EVERY 1 MINUTE
TO latest_skin_ranking
AS SELECT toUInt32(row_number() OVER (ORDER BY value DESC, id)) AS rank, id, value
FROM (
    SELECT id, toUnixTimestamp64Milli(at) AS value FROM skin_firsts
);

CREATE TABLE IF NOT EXISTS name_change_ranking (
    rank UInt32,
    id UInt64,
    value Int64,
    PROJECTION by_id (SELECT * ORDER BY id)
) ENGINE = MergeTree
ORDER BY rank;

CREATE MATERIALIZED VIEW IF NOT EXISTS name_change_ranking_refresh
REFRESH EVERY 1 MINUTE
TO name_change_ranking
AS SELECT toUInt32(row_number() OVER (ORDER BY value DESC, id)) AS rank, id, value
FROM (
    SELECT pid AS id, toInt64(sum(changes)) AS value FROM player_name_changes GROUP BY pid
);

CREATE TABLE IF NOT EXISTS skin_trending_ranking (
    rank UInt32,
    id UInt64,
    value Int64,
    PROJECTION by_id (SELECT * ORDER BY id)
) ENGINE = MergeTree
ORDER BY rank;

CREATE MATERIALIZED VIEW IF NOT EXISTS skin_trending_ranking_refresh
REFRESH EVERY 5 MINUTE
TO skin_trending_ranking
AS SELECT toUInt32(row_number() OVER (ORDER BY value DESC, id)) AS rank, id, value
FROM (
    SELECT skin_id AS id, toInt64(uniqExact(pid)) AS value FROM skin_equips_window
    WHERE at >= now() - INTERVAL 7 DAY AND skin_id NOT IN (SELECT id FROM vanilla_skins)
    GROUP BY skin_id
);
