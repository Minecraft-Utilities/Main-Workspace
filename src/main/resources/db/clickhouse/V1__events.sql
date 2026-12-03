CREATE TABLE IF NOT EXISTS events (
    id UInt64,
    pid UInt64,
    kind Enum8('skin' = 1, 'cape' = 2, 'name' = 3),
    value Variant(Int64, String),
    at DateTime64(3, 'UTC'),
    batch UInt64
) ENGINE = MergeTree
ORDER BY (pid, kind, at, id)
SETTINGS fsync_after_insert = 1, fsync_part_directory = 1, non_replicated_deduplication_window = 1000, index_granularity = 1024;
