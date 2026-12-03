DROP TABLE IF EXISTS migrate_names;

CREATE TABLE migrate_names (
    pid UInt64,
    at DateTime64(3, 'UTC'),
    name String,
    initial UInt8,
    change UInt8
) ENGINE = MergeTree
ORDER BY (at, pid);

INSERT INTO migrate_names
SELECT pid, at, name, initial, change
FROM postgresql(migrate_event_store_pg, schema = 'migrator', table = 'name_events');
