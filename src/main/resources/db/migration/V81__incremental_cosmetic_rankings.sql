-- Ranking updates only need the cosmetics whose owner total or first sighting moved, not every ranked row.
CREATE TABLE cosmetic_rank_dirty (
	seq bigserial PRIMARY KEY,
	kind smallint NOT NULL,
	id bigint NOT NULL
);

CREATE FUNCTION mark_cosmetic_rank_dirty() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
	IF TG_OP = 'DELETE' THEN
		INSERT INTO cosmetic_rank_dirty (kind, id) VALUES (OLD.kind, OLD.id);
	ELSIF TG_OP = 'INSERT' THEN
		INSERT INTO cosmetic_rank_dirty (kind, id) VALUES (NEW.kind, NEW.id);
	ELSIF NEW.unique_owners IS DISTINCT FROM OLD.unique_owners
			OR NEW.first_at IS DISTINCT FROM OLD.first_at THEN
		INSERT INTO cosmetic_rank_dirty (kind, id) VALUES (NEW.kind, NEW.id);
	END IF;
	RETURN NULL;
END;
$$;

CREATE TRIGGER cosmetic_read_rank_dirty
	AFTER INSERT OR UPDATE OR DELETE ON cosmetic_read
	FOR EACH ROW EXECUTE FUNCTION mark_cosmetic_rank_dirty();
