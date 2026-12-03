-- Texture ids are 256-bit hashes stored as hex strings with leading zeros dropped. As 32 byte
-- values the columns and every index over them shrink by about half.
-- The leaderboard index is dropped first so the column rewrite does not rebuild it, then recreated
-- as a partial index over the skins that are actually ranked.
DROP INDEX idx_skins_unique_owners_id;

ALTER TABLE skins ALTER COLUMN texture_id TYPE bytea USING decode(lpad(texture_id, 64, '0'), 'hex');
ALTER TABLE capes ALTER COLUMN texture_id TYPE bytea USING decode(lpad(texture_id, 64, '0'), 'hex');

CREATE INDEX idx_skins_unique_owners_id ON skins (unique_owners DESC, id ASC) WHERE unique_owners > 1;
