-- Compares ClickHouse with counts taken straight from the old Postgres tables (migrator.expected and the
-- unique_*, name_change_counts and *_firsts tables). Each row is: label, expected, actual, ok.
-- Mismatch checks expect 0. join_use_nulls = 0 makes a missing side compare as 0, so an id present on one
-- side only counts as a mismatch.
WITH
    source_counts AS (SELECT * FROM postgresql(migrate_event_store_pg, schema = 'migrator', table = 'expected'))
SELECT label, expected_value, actual_value, toUInt8(expected_value = actual_value) AS ok
FROM (
    SELECT 'events: skin' AS label, toInt64((SELECT skin_events FROM source_counts)) AS expected_value, toInt64((SELECT count() FROM events WHERE kind = 'skin')) AS actual_value
    UNION ALL SELECT 'events: cape', toInt64((SELECT cape_events FROM source_counts)), toInt64((SELECT count() FROM events WHERE kind = 'cape'))
    UNION ALL SELECT 'events: name', toInt64((SELECT name_events FROM source_counts)), toInt64((SELECT count() FROM events WHERE kind = 'name'))
    UNION ALL SELECT 'events: ids are 1..n', toInt64((SELECT count() FROM events)), toInt64((SELECT max(id) FROM events))
    UNION ALL SELECT 'events: ids out of time order', toInt64(0), toInt64((
        SELECT countIf(at < previous_at)
        FROM (
            SELECT at, lagInFrame(at, 1, at) OVER (ORDER BY id ROWS BETWEEN 1 PRECEDING AND CURRENT ROW) AS previous_at
            FROM events
            SETTINGS max_bytes_before_external_sort = 4000000000
        )
    ))
    UNION ALL SELECT 'owners: skin pairs', toInt64((SELECT skin_pairs FROM source_counts)), toInt64((SELECT count() FROM skin_owners))
    UNION ALL SELECT 'owners: cape pairs', toInt64((SELECT cape_pairs FROM source_counts)), toInt64((SELECT count() FROM cape_owners))
    UNION ALL SELECT 'owners: skin ordinals not 1..n', toInt64(0), toInt64((
        SELECT count() FROM (SELECT id, max(ordinal) AS top, count() AS owners FROM skin_owners GROUP BY id) WHERE top != owners
    ))
    UNION ALL SELECT 'owners: cape ordinals not 1..n', toInt64(0), toInt64((
        SELECT count() FROM (SELECT id, max(ordinal) AS top, count() AS owners FROM cape_owners GROUP BY id) WHERE top != owners
    ))
    UNION ALL SELECT 'heads: skin rows', toInt64((SELECT skins_with_owner FROM source_counts)), toInt64((SELECT count() FROM skin_heads))
    UNION ALL SELECT 'heads: cape rows', toInt64((SELECT capes_with_owner FROM source_counts)), toInt64((SELECT count() FROM cape_heads))
    UNION ALL SELECT 'heads: skins differing from unique owners', toInt64(0), toInt64((
        SELECT count() FROM skin_heads AS stored
        FULL OUTER JOIN postgresql(migrate_event_store_pg, schema = 'migrator', table = 'unique_skin_owners') AS source ON stored.id = toUInt64(source.id)
        WHERE stored.batch != 0 OR stored.ordinal != source.owners SETTINGS join_use_nulls = 0
    ))
    UNION ALL SELECT 'heads: capes differing from unique owners', toInt64(0), toInt64((
        SELECT count() FROM cape_heads AS stored
        FULL OUTER JOIN postgresql(migrate_event_store_pg, schema = 'migrator', table = 'unique_cape_owners') AS source ON stored.id = toUInt64(source.id)
        WHERE stored.batch != 0 OR stored.ordinal != source.owners SETTINGS join_use_nulls = 0
    ))
    UNION ALL SELECT 'batch 0: rows with another batch', toInt64(0), toInt64((
        SELECT (SELECT countIf(batch != 0) FROM events) + (SELECT countIf(batch != 0) FROM skin_owners) + (SELECT countIf(batch != 0) FROM cape_owners)
    ))
    UNION ALL SELECT 'unique owners: skins differing', toInt64(0), toInt64((
        SELECT count() FROM (SELECT id, sum(unique_owners) AS owners FROM skin_totals GROUP BY id) AS stored
        FULL OUTER JOIN postgresql(migrate_event_store_pg, schema = 'migrator', table = 'unique_skin_owners') AS source ON stored.id = toUInt64(source.id)
        WHERE stored.owners != source.owners SETTINGS join_use_nulls = 0
    ))
    UNION ALL SELECT 'unique owners: capes differing', toInt64(0), toInt64((
        SELECT count() FROM (SELECT id, sum(unique_owners) AS owners FROM cape_totals GROUP BY id) AS stored
        FULL OUTER JOIN postgresql(migrate_event_store_pg, schema = 'migrator', table = 'unique_cape_owners') AS source ON stored.id = toUInt64(source.id)
        WHERE stored.owners != source.owners SETTINGS join_use_nulls = 0
    ))
    UNION ALL SELECT 'current owners: skins differing', toInt64(0), toInt64((
        SELECT count() FROM (SELECT id, sum(current_owners) AS owners FROM skin_totals GROUP BY id) AS stored
        FULL OUTER JOIN postgresql(migrate_event_store_pg, schema = 'migrator', table = 'current_skin_owners') AS source ON stored.id = toUInt64(source.id)
        WHERE stored.owners != source.owners SETTINGS join_use_nulls = 0
    ))
    UNION ALL SELECT 'current owners: capes differing', toInt64(0), toInt64((
        SELECT count() FROM (SELECT id, sum(current_owners) AS owners FROM cape_totals GROUP BY id) AS stored
        FULL OUTER JOIN postgresql(migrate_event_store_pg, schema = 'migrator', table = 'current_cape_owners') AS source ON stored.id = toUInt64(source.id)
        WHERE stored.owners != source.owners SETTINGS join_use_nulls = 0
    ))
    UNION ALL SELECT 'name changes: players differing', toInt64(0), toInt64((
        SELECT count() FROM (SELECT pid, sum(changes) AS changes FROM player_name_changes GROUP BY pid) AS stored
        FULL OUTER JOIN postgresql(migrate_event_store_pg, schema = 'migrator', table = 'name_change_counts') AS source ON stored.pid = toUInt64(source.pid)
        WHERE stored.changes != source.changes SETTINGS join_use_nulls = 0
    ))
    UNION ALL SELECT 'first owners: skins', toInt64((SELECT skin_firsts FROM source_counts)), toInt64((SELECT count() FROM skin_firsts))
    UNION ALL SELECT 'first owners: capes', toInt64((SELECT cape_firsts FROM source_counts)), toInt64((SELECT count() FROM cape_firsts))
    UNION ALL SELECT 'first owners: skins differing', toInt64(0), toInt64((
        SELECT count() FROM skin_firsts AS stored
        INNER JOIN postgresql(migrate_event_store_pg, schema = 'migrator', table = 'skin_firsts') AS source ON stored.id = toUInt64(source.id)
        WHERE stored.pid != source.pid OR stored.at != source.at
    ))
    UNION ALL SELECT 'first owners: capes differing', toInt64(0), toInt64((
        SELECT count() FROM cape_firsts AS stored
        INNER JOIN postgresql(migrate_event_store_pg, schema = 'migrator', table = 'cape_firsts') AS source ON stored.id = toUInt64(source.id)
        WHERE stored.pid != source.pid OR stored.at != source.at
    ))
    UNION ALL SELECT 'stats totals: players', toInt64((SELECT players FROM source_counts)), toInt64((SELECT sum(players) FROM stats_totals))
    UNION ALL SELECT 'stats totals: skins', toInt64((SELECT skins_with_owner FROM source_counts)), toInt64((SELECT sum(skins) FROM stats_totals))
    UNION ALL SELECT 'stats totals: capes', toInt64((SELECT capes_with_owner FROM source_counts)), toInt64((SELECT sum(capes) FROM stats_totals))
    UNION ALL SELECT 'stats totals: name changes', toInt64((SELECT name_changes FROM source_counts)), toInt64((SELECT sum(name_changes) FROM stats_totals))
    UNION ALL SELECT 'stats per minute: sums differing from totals', toInt64(0), toInt64((
        SELECT toUInt64(abs(toInt64(sum(players)) - (SELECT toInt64(sum(players)) FROM stats_totals)))
             + toUInt64(abs(toInt64(sum(skins)) - (SELECT toInt64(sum(skins)) FROM stats_totals)))
             + toUInt64(abs(toInt64(sum(capes)) - (SELECT toInt64(sum(capes)) FROM stats_totals)))
             + toUInt64(abs(toInt64(sum(name_changes)) - (SELECT toInt64(sum(name_changes)) FROM stats_totals)))
        FROM stats_minutely
    ))
    UNION ALL SELECT 'rankings: skins', toInt64((SELECT ranked_skins FROM source_counts)), toInt64((SELECT count() FROM skin_ranking))
    UNION ALL SELECT 'rankings: capes', toInt64((SELECT capes_with_owner FROM source_counts)), toInt64((SELECT count() FROM cape_ranking))
    UNION ALL SELECT 'rankings: latest skins', toInt64((SELECT skin_firsts FROM source_counts)), toInt64((SELECT count() FROM latest_skin_ranking))
    UNION ALL SELECT 'rankings: name changes', toInt64((SELECT ranked_name_changers FROM source_counts)), toInt64((SELECT count() FROM name_change_ranking))
    UNION ALL SELECT 'vanilla skins', toInt64((SELECT vanilla_skins FROM source_counts)), toInt64((SELECT count() FROM vanilla_skins))
)
ORDER BY label
FORMAT TSV;
