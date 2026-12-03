-- Totals are written as one delta per cosmetic: unique owners from the owner rows, current owners from players.
-- The ids are cast because postgresql() returns Nullable(Int64), and unioning that with UInt64 makes a Variant.
INSERT INTO skin_totals (id, unique_owners, current_owners)
SELECT id, sum(unique_owners), sum(current_owners)
FROM (
    SELECT id, toInt64(count()) AS unique_owners, toInt64(0) AS current_owners FROM skin_owners GROUP BY id
    UNION ALL
    SELECT toUInt64(id), toInt64(0), toInt64(owners)
    FROM postgresql(migrate_event_store_pg, schema = 'migrator', table = 'current_skin_owners')
)
GROUP BY id
SETTINGS max_bytes_before_external_group_by = 4000000000;

INSERT INTO cape_totals (id, unique_owners, current_owners)
SELECT id, sum(unique_owners), sum(current_owners)
FROM (
    SELECT id, toInt64(count()) AS unique_owners, toInt64(0) AS current_owners FROM cape_owners GROUP BY id
    UNION ALL
    SELECT toUInt64(id), toInt64(0), toInt64(owners)
    FROM postgresql(migrate_event_store_pg, schema = 'migrator', table = 'current_cape_owners')
)
GROUP BY id
SETTINGS max_bytes_before_external_group_by = 4000000000;

INSERT INTO skin_firsts (id, pid, at)
SELECT id, pid, at FROM postgresql(migrate_event_store_pg, schema = 'migrator', table = 'skin_firsts');

INSERT INTO cape_firsts (id, pid, at)
SELECT id, pid, at FROM postgresql(migrate_event_store_pg, schema = 'migrator', table = 'cape_firsts');
