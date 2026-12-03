-- Ordinals number each cosmetic's owners 1..n by (first_seen, pid), the order the relay would have assigned them.
-- Everything is batch 0, so the relay (batches start at 1) sees it all through its batch < N filters.
INSERT INTO skin_owners (id, ordinal, pid, at, batch)
SELECT id, row_number() OVER (PARTITION BY id ORDER BY first_seen, pid), pid, first_seen, 0
FROM migrate_adoptions
WHERE kind = 'skin'
SETTINGS max_bytes_before_external_sort = 4000000000;

INSERT INTO cape_owners (id, ordinal, pid, at, batch)
SELECT id, row_number() OVER (PARTITION BY id ORDER BY first_seen, pid), pid, first_seen, 0
FROM migrate_adoptions
WHERE kind = 'cape'
SETTINGS max_bytes_before_external_sort = 4000000000;

-- One head per cosmetic: its highest ordinal after batch 0, which is its owner count.
INSERT INTO skin_heads (id, batch, ordinal)
SELECT id, 0, max(ordinal) FROM skin_owners GROUP BY id;

INSERT INTO cape_heads (id, batch, ordinal)
SELECT id, 0, max(ordinal) FROM cape_owners GROUP BY id;
