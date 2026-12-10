-- The Postgres outbox keeps every event until its batch is deleted after the insert, so a part lost to a crash is
-- replayed. That makes the per-insert fsyncs pure I/O cost.
ALTER TABLE events MODIFY SETTING fsync_after_insert = 0, fsync_part_directory = 0;
ALTER TABLE skin_owners MODIFY SETTING fsync_after_insert = 0, fsync_part_directory = 0;
ALTER TABLE cape_owners MODIFY SETTING fsync_after_insert = 0, fsync_part_directory = 0;
ALTER TABLE skin_heads MODIFY SETTING fsync_after_insert = 0, fsync_part_directory = 0;
ALTER TABLE cape_heads MODIFY SETTING fsync_after_insert = 0, fsync_part_directory = 0;
ALTER TABLE skin_totals MODIFY SETTING fsync_after_insert = 0, fsync_part_directory = 0;
ALTER TABLE cape_totals MODIFY SETTING fsync_after_insert = 0, fsync_part_directory = 0;
ALTER TABLE skin_firsts MODIFY SETTING fsync_after_insert = 0, fsync_part_directory = 0;
ALTER TABLE cape_firsts MODIFY SETTING fsync_after_insert = 0, fsync_part_directory = 0;
ALTER TABLE player_name_changes MODIFY SETTING fsync_after_insert = 0, fsync_part_directory = 0;
ALTER TABLE stats_minutely MODIFY SETTING fsync_after_insert = 0, fsync_part_directory = 0;
ALTER TABLE stats_totals MODIFY SETTING fsync_after_insert = 0, fsync_part_directory = 0;
ALTER TABLE skin_equips_window MODIFY SETTING fsync_after_insert = 0, fsync_part_directory = 0;
