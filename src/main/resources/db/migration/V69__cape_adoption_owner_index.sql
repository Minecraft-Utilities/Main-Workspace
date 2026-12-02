-- The cape owners list pages one cape's adoptions by first_seen. Without this, popular capes
-- sort every adoption row of the cape on each page request.
-- player_id is INCLUDE'd so the username join and the count never touch the heap.
-- If player_cape_adoptions is very large at deploy time, run this as
--   CREATE INDEX CONCURRENTLY ...;
-- outside of the Flyway transaction instead.
CREATE INDEX idx_player_cape_adoptions_cape_first_seen
    ON player_cape_adoptions (cape_id, first_seen DESC) INCLUDE (player_id);
