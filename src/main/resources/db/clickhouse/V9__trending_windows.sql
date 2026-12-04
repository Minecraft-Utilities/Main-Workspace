-- The refreshes are hourly, so a 24 hour window is as fresh as the 7 day one and costs a fraction of the scan.
DROP VIEW IF EXISTS skin_trending_ranking_refresh;
DROP TABLE IF EXISTS skin_trending_ranking;

CREATE TABLE skin_trending_24h_ranking (
    rank UInt32,
    id UInt64,
    value Int64
) ENGINE = MergeTree
ORDER BY rank
SETTINGS index_granularity = 1024;

CREATE MATERIALIZED VIEW skin_trending_24h_ranking_refresh
REFRESH EVERY 1 HOUR
TO skin_trending_24h_ranking
AS SELECT toUInt32(row_number() OVER (ORDER BY value DESC, id)) AS rank, id, value
FROM (
    SELECT skin_id AS id, toInt64(uniqExact(pid)) AS value FROM skin_equips_window
    WHERE at >= now() - INTERVAL 1 DAY AND skin_id NOT IN (SELECT id FROM vanilla_skins)
    GROUP BY skin_id
    ORDER BY value DESC, id LIMIT 10000
);

CREATE TABLE skin_trending_7d_ranking (
    rank UInt32,
    id UInt64,
    value Int64
) ENGINE = MergeTree
ORDER BY rank
SETTINGS index_granularity = 1024;

CREATE MATERIALIZED VIEW skin_trending_7d_ranking_refresh
REFRESH EVERY 1 HOUR OFFSET 30 MINUTE
TO skin_trending_7d_ranking
AS SELECT toUInt32(row_number() OVER (ORDER BY value DESC, id)) AS rank, id, value
FROM (
    SELECT skin_id AS id, toInt64(uniqExact(pid)) AS value FROM skin_equips_window
    WHERE at >= now() - INTERVAL 7 DAY AND skin_id NOT IN (SELECT id FROM vanilla_skins)
    GROUP BY skin_id
    ORDER BY value DESC, id LIMIT 10000
);
