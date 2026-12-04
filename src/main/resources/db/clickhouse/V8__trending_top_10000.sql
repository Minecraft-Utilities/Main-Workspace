-- Ranking every skin made each refresh sort and write millions of rows nobody pages to; keep the rows the leaderboard can reach, like the other rankings.
DROP VIEW IF EXISTS skin_trending_ranking_refresh;

CREATE MATERIALIZED VIEW skin_trending_ranking_refresh
REFRESH EVERY 1 HOUR
TO skin_trending_ranking
AS SELECT toUInt32(row_number() OVER (ORDER BY value DESC, id)) AS rank, id, value
FROM (
    SELECT skin_id AS id, toInt64(uniqExact(pid)) AS value FROM skin_equips_window
    WHERE at >= now() - INTERVAL 7 DAY AND skin_id NOT IN (SELECT id FROM vanilla_skins)
    GROUP BY skin_id
    ORDER BY value DESC, id LIMIT 10000
);
