-- Event ids are 1..n in time order. They are assigned by reading the time-sorted staging table on one thread
-- with rowNumberInAllBlocks(), which streams, where a global row_number() window would hold every row in memory.
DROP TABLE IF EXISTS migrate_events;

CREATE TABLE migrate_events (
    at DateTime64(3, 'UTC'),
    pid UInt64,
    kind Enum8('skin' = 1, 'cape' = 2, 'name' = 3),
    value Variant(Int64, String)
) ENGINE = MergeTree
ORDER BY (at, pid, kind);

INSERT INTO migrate_events
SELECT t, pid, 'skin', CAST(toInt64(id), 'Variant(Int64, String)')
FROM migrate_adoptions
ARRAY JOIN if(last_equipped_at IS NULL, [first_seen], [first_seen, assumeNotNull(last_equipped_at)]) AS t
WHERE kind = 'skin';

INSERT INTO migrate_events
SELECT t, pid, 'cape', CAST(toInt64(id), 'Variant(Int64, String)')
FROM migrate_adoptions
ARRAY JOIN if(last_equipped_at IS NULL, [first_seen], [first_seen, assumeNotNull(last_equipped_at)]) AS t
WHERE kind = 'cape';

-- Without the setting a numeric name such as '123' would be stored as an Int64 instead of a String.
INSERT INTO migrate_events
SELECT at, pid, 'name', CAST(name, 'Variant(Int64, String)')
FROM migrate_names
SETTINGS cast_string_to_variant_use_inference = 0;

INSERT INTO events (id, pid, kind, value, at, batch)
SELECT rowNumberInAllBlocks() + 1, pid, kind, value, at, 0
FROM (SELECT at, pid, kind, value FROM migrate_events ORDER BY at, pid, kind)
SETTINGS max_threads = 1, max_bytes_before_external_sort = 4000000000;
