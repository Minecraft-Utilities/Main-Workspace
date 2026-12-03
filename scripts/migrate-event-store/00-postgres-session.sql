-- Session settings for every big Postgres statement of the migration, included by 10 and 20.
--
-- The sources are joined to players by a random uuid. Left to itself the planner merge-joins players_uuid_key with
-- the adoption primary key (or probes players_uuid_key in a nested loop), which reads both heaps in random order
-- and is IO bound for the better part of an hour. With merge joins, nested loops and index and bitmap scans off,
-- the only plan left is a parallel sequential scan of each side into a parallel hash join.
SET enable_mergejoin = off;
SET enable_nestloop = off;
SET enable_indexscan = off;
SET enable_indexonlyscan = off;
SET enable_bitmapscan = off;
-- A parallel hash join may use work_mem * hash_mem_multiplier per participant; the uuid to pid table needs a few GB
-- in total, so a single participant's share covers most of it and the join never batches to disk.
SET work_mem = '1GB';
SET hash_mem_multiplier = 4;
-- Parallel hash joins live in /dev/shm, which managed hosts often keep too small; MIGRATE_PG_PARALLEL_WORKERS=0
-- trades the speed for a serial join in backend memory.
SET max_parallel_workers_per_gather = :parallel_workers;
SET parallel_setup_cost = 0;
SET parallel_tuple_cost = 0;
SET min_parallel_table_scan_size = 0;
