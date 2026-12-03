-- Staging tables are prefixed migrate_ and dropped when verification passes. Reading each Postgres source once
-- into a table sorted for what comes next keeps the heavy steps (event ids, ordinals) local to ClickHouse.
DROP TABLE IF EXISTS migrate_adoptions;

CREATE TABLE migrate_adoptions (
    kind Enum8('skin' = 1, 'cape' = 2),
    id UInt64,
    pid UInt64,
    first_seen DateTime64(3, 'UTC'),
    last_equipped_at Nullable(DateTime64(3, 'UTC'))
) ENGINE = MergeTree
ORDER BY (kind, id, first_seen, pid);

INSERT INTO migrate_adoptions
SELECT 'skin', id, pid, first_seen, last_equipped_at
FROM postgresql(migrate_event_store_pg, schema = 'migrator', table = 'skin_adoptions');

INSERT INTO migrate_adoptions
SELECT 'cape', id, pid, first_seen, last_equipped_at
FROM postgresql(migrate_event_store_pg, schema = 'migrator', table = 'cape_adoptions');
