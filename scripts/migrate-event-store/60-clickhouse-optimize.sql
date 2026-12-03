-- The bulk inserts leave one part per block. Merging them now means the first relay batches and the first
-- reads see a handful of parts instead of hundreds.
OPTIMIZE TABLE events FINAL;
OPTIMIZE TABLE skin_owners FINAL;
OPTIMIZE TABLE cape_owners FINAL;
OPTIMIZE TABLE skin_heads FINAL;
OPTIMIZE TABLE cape_heads FINAL;
OPTIMIZE TABLE skin_totals FINAL;
OPTIMIZE TABLE cape_totals FINAL;
OPTIMIZE TABLE skin_firsts FINAL;
OPTIMIZE TABLE cape_firsts FINAL;
OPTIMIZE TABLE player_name_changes FINAL;
OPTIMIZE TABLE stats_minutely FINAL;
OPTIMIZE TABLE skin_equips_window FINAL;
