-- The skin owners list pages one skin's adoptions by first_seen. Without this, popular skins
-- sort every adoption row of the skin on each page request.
-- player_id is INCLUDE'd so the username join and the count never touch the heap.
-- If player_skin_adoptions is very large at deploy time, run this as
--   CREATE INDEX CONCURRENTLY ...;
-- outside of the Flyway transaction instead.
CREATE INDEX idx_player_skin_adoptions_skin_first_seen
    ON player_skin_adoptions (skin_id, first_seen DESC) INCLUDE (player_id);
