-- Counters follow the relay's rules: a player counts when their initial name is written, a skin or cape when
-- its first owner is assigned, and a name change for every non-initial name.
INSERT INTO player_name_changes (pid, changes)
SELECT pid, count() FROM migrate_names WHERE change = 1 GROUP BY pid
SETTINGS max_bytes_before_external_group_by = 4000000000;

INSERT INTO stats_minutely (minute, players, skins, capes, name_changes)
SELECT minute, sum(players), sum(skins), sum(capes), sum(name_changes)
FROM (
    SELECT toDateTime(toStartOfMinute(at), 'UTC') AS minute, count() AS players, toUInt64(0) AS skins, toUInt64(0) AS capes, toUInt64(0) AS name_changes
    FROM migrate_names WHERE initial = 1 GROUP BY minute
    UNION ALL
    SELECT toDateTime(toStartOfMinute(at), 'UTC'), toUInt64(0), count(), toUInt64(0), toUInt64(0)
    FROM skin_owners WHERE ordinal = 1 GROUP BY 1
    UNION ALL
    SELECT toDateTime(toStartOfMinute(at), 'UTC'), toUInt64(0), toUInt64(0), count(), toUInt64(0)
    FROM cape_owners WHERE ordinal = 1 GROUP BY 1
    UNION ALL
    SELECT toDateTime(toStartOfMinute(at), 'UTC'), toUInt64(0), toUInt64(0), toUInt64(0), count()
    FROM migrate_names WHERE change = 1 GROUP BY 1
)
GROUP BY minute;

INSERT INTO stats_totals (players, skins, capes, name_changes)
SELECT
    (SELECT count() FROM migrate_names WHERE initial = 1),
    (SELECT count() FROM skin_owners WHERE ordinal = 1),
    (SELECT count() FROM cape_owners WHERE ordinal = 1),
    (SELECT count() FROM migrate_names WHERE change = 1);

INSERT INTO skin_equips_window (skin_id, pid, at)
SELECT assumeNotNull(variantElement(value, 'Int64')), pid, at
FROM events
WHERE kind = 'skin' AND at >= now() - INTERVAL 8 DAY;

INSERT INTO vanilla_skins (id)
SELECT id FROM postgresql(migrate_event_store_pg, schema = 'migrator', table = 'vanilla_skins');
