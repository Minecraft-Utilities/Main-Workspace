-- The trending ranking refreshes on its own schedule; forcing one now means no reader sees a ranking built from a
-- half-loaded table.
SYSTEM REFRESH VIEW skin_trending_ranking_refresh;
SYSTEM WAIT VIEW skin_trending_ranking_refresh;
