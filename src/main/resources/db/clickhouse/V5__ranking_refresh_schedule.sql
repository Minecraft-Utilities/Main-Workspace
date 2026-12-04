-- Ranking every row (21M skins) made each refresh cost several CPU-seconds, once a minute. Pages are only
-- served from the top, so each ranking keeps the rows its leaderboard can reach and runs on two threads.
-- OFFSET keeps the five-minute refreshes off the minute skin_trending_ranking_refresh fires on.
DROP VIEW IF EXISTS skin_ranking_refresh;

CREATE MATERIALIZED VIEW skin_ranking_refresh
REFRESH EVERY 5 MINUTE OFFSET 2 MINUTE
TO skin_ranking
AS SELECT toUInt32(row_number() OVER (ORDER BY value DESC, id)) AS rank, id, value
FROM (
    SELECT id, toInt64(sum(unique_owners)) AS value FROM skin_totals GROUP BY id HAVING value > 1
    ORDER BY value DESC, id LIMIT 10000
)
SETTINGS max_threads = 2;

DROP VIEW IF EXISTS latest_skin_ranking_refresh;

CREATE MATERIALIZED VIEW latest_skin_ranking_refresh
REFRESH EVERY 1 MINUTE
TO latest_skin_ranking
AS SELECT toUInt32(row_number() OVER (ORDER BY value DESC, id)) AS rank, id, value
FROM (
    SELECT id, toUnixTimestamp64Milli(at) AS value FROM skin_firsts ORDER BY value DESC, id LIMIT 10000
)
SETTINGS max_threads = 2;

DROP VIEW IF EXISTS name_change_ranking_refresh;

CREATE MATERIALIZED VIEW name_change_ranking_refresh
REFRESH EVERY 5 MINUTE OFFSET 3 MINUTE
TO name_change_ranking
AS SELECT toUInt32(row_number() OVER (ORDER BY value DESC, id)) AS rank, id, value
FROM (
    SELECT pid AS id, toInt64(sum(changes)) AS value FROM player_name_changes GROUP BY pid
    ORDER BY value DESC, id LIMIT 1000
)
SETTINGS max_threads = 2;
