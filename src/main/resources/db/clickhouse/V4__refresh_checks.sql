CREATE TABLE IF NOT EXISTS refresh_checks (
    pid UInt64 CODEC(Delta, ZSTD),
    at DateTime('UTC') CODEC(Delta, ZSTD),
    changed UInt8 CODEC(ZSTD),
    since_last_s Nullable(UInt32) CODEC(ZSTD)
) ENGINE = MergeTree
ORDER BY (pid, at)
TTL at + INTERVAL 90 DAY;
