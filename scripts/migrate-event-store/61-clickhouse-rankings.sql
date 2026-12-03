-- Every ranking refreshes on its own schedule; forcing one now means no reader sees a ranking built from a
-- half-loaded table.
SYSTEM REFRESH VIEW skin_ranking_refresh;
SYSTEM REFRESH VIEW cape_ranking_refresh;
SYSTEM REFRESH VIEW latest_skin_ranking_refresh;
SYSTEM REFRESH VIEW name_change_ranking_refresh;
SYSTEM REFRESH VIEW skin_trending_ranking_refresh;
SYSTEM WAIT VIEW skin_ranking_refresh;
SYSTEM WAIT VIEW cape_ranking_refresh;
SYSTEM WAIT VIEW latest_skin_ranking_refresh;
SYSTEM WAIT VIEW name_change_ranking_refresh;
SYSTEM WAIT VIEW skin_trending_ranking_refresh;
