CREATE TABLE IF NOT EXISTS skin_owners (
    id UInt64,
    ordinal UInt64,
    pid UInt64,
    at DateTime64(3, 'UTC'),
    batch UInt64,
    PROJECTION by_pair (SELECT * ORDER BY (id, pid))
) ENGINE = MergeTree
ORDER BY (id, ordinal)
SETTINGS fsync_after_insert = 1, fsync_part_directory = 1, non_replicated_deduplication_window = 1000, index_granularity = 1024;

CREATE TABLE IF NOT EXISTS cape_owners (
    id UInt64,
    ordinal UInt64,
    pid UInt64,
    at DateTime64(3, 'UTC'),
    batch UInt64,
    PROJECTION by_pair (SELECT * ORDER BY (id, pid))
) ENGINE = MergeTree
ORDER BY (id, ordinal)
SETTINGS fsync_after_insert = 1, fsync_part_directory = 1, non_replicated_deduplication_window = 1000, index_granularity = 1024;

-- The highest ordinal a cosmetic had after each batch that gave it new owners. The relay reads it with
-- batch < N, so a lookup touches one row per batch instead of every owner of a popular cosmetic.
CREATE TABLE IF NOT EXISTS skin_heads (
    id UInt64,
    batch UInt64,
    ordinal UInt64
) ENGINE = MergeTree
ORDER BY (id, batch)
SETTINGS fsync_after_insert = 1, fsync_part_directory = 1, non_replicated_deduplication_window = 1000, index_granularity = 1024;

CREATE TABLE IF NOT EXISTS cape_heads (
    id UInt64,
    batch UInt64,
    ordinal UInt64
) ENGINE = MergeTree
ORDER BY (id, batch)
SETTINGS fsync_after_insert = 1, fsync_part_directory = 1, non_replicated_deduplication_window = 1000, index_granularity = 1024;

CREATE TABLE IF NOT EXISTS skin_totals (
    id UInt64,
    unique_owners Int64,
    current_owners Int64
) ENGINE = SummingMergeTree
ORDER BY id
SETTINGS fsync_after_insert = 1, fsync_part_directory = 1, non_replicated_deduplication_window = 1000, index_granularity = 1024;

CREATE TABLE IF NOT EXISTS cape_totals (
    id UInt64,
    unique_owners Int64,
    current_owners Int64
) ENGINE = SummingMergeTree
ORDER BY id
SETTINGS fsync_after_insert = 1, fsync_part_directory = 1, non_replicated_deduplication_window = 1000, index_granularity = 1024;

CREATE TABLE IF NOT EXISTS skin_firsts (
    id UInt64,
    pid UInt64,
    at DateTime64(3, 'UTC')
) ENGINE = MergeTree
ORDER BY id
SETTINGS fsync_after_insert = 1, fsync_part_directory = 1, non_replicated_deduplication_window = 1000, index_granularity = 1024;

CREATE TABLE IF NOT EXISTS cape_firsts (
    id UInt64,
    pid UInt64,
    at DateTime64(3, 'UTC')
) ENGINE = MergeTree
ORDER BY id
SETTINGS fsync_after_insert = 1, fsync_part_directory = 1, non_replicated_deduplication_window = 1000, index_granularity = 1024;

CREATE TABLE IF NOT EXISTS player_name_changes (
    pid UInt64,
    changes UInt64
) ENGINE = SummingMergeTree
ORDER BY pid
SETTINGS fsync_after_insert = 1, fsync_part_directory = 1, non_replicated_deduplication_window = 1000, index_granularity = 1024;

CREATE TABLE IF NOT EXISTS stats_minutely (
    minute DateTime('UTC'),
    players UInt64,
    skins UInt64,
    capes UInt64,
    name_changes UInt64
) ENGINE = SummingMergeTree
ORDER BY minute
SETTINGS fsync_after_insert = 1, fsync_part_directory = 1, non_replicated_deduplication_window = 1000, index_granularity = 1024;

CREATE TABLE IF NOT EXISTS stats_totals (
    players UInt64,
    skins UInt64,
    capes UInt64,
    name_changes UInt64
) ENGINE = SummingMergeTree
ORDER BY tuple()
SETTINGS fsync_after_insert = 1, fsync_part_directory = 1, non_replicated_deduplication_window = 1000, index_granularity = 1024;

CREATE TABLE IF NOT EXISTS skin_equips_window (
    skin_id UInt64,
    pid UInt64,
    at DateTime64(3, 'UTC')
) ENGINE = MergeTree
ORDER BY (skin_id, pid)
TTL toDateTime(at) + INTERVAL 8 DAY
SETTINGS fsync_after_insert = 1, fsync_part_directory = 1, non_replicated_deduplication_window = 1000, index_granularity = 1024;
