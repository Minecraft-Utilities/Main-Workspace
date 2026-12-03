-- 87% of players have no cape, so the full index spends most of its size on NULL entries nothing
-- reads. Built concurrently because players is too large to lock, which is why this migration runs
-- outside a transaction (see the .conf file).
-- A failed concurrent build leaves an invalid index that IF NOT EXISTS would accept as done, so a
-- retry has to drop it first.
DROP INDEX CONCURRENTLY IF EXISTS idx_players_cape_id_not_null;

CREATE INDEX CONCURRENTLY idx_players_cape_id_not_null
    ON players (cape_id) WHERE cape_id IS NOT NULL;

DROP INDEX CONCURRENTLY IF EXISTS idx_players_cape_id;
