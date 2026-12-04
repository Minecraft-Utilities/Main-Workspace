-- Trending covers seven days, so an hour of staleness does not move it, while each refresh scans the whole window.
ALTER TABLE skin_trending_ranking_refresh MODIFY REFRESH EVERY 1 HOUR;
