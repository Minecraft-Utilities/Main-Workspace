-- Flattens the old tables into migrator.* so ClickHouse reads each source with one sequential scan through
-- postgresql(). The uuid to pid join happens here, once, against migrator.pids from step 10.
-- Tables are UNLOGGED: they are scratch data and must not add WAL on top of the migration.
\ir 00-postgres-session.sql

DROP TABLE IF EXISTS migrator.skin_adoptions, migrator.cape_adoptions, migrator.name_events,
    migrator.current_skin_owners, migrator.current_cape_owners, migrator.skin_firsts, migrator.cape_firsts,
    migrator.unique_skin_owners, migrator.unique_cape_owners, migrator.name_change_counts,
    migrator.vanilla_skins, migrator.expected;

-- The planner needs current statistics on the big sources to choose hash joins and parallel scans.
ANALYZE player_skin_adoptions;
ANALYZE player_cape_adoptions;
ANALYZE username_change_events;
ANALYZE skins;
ANALYZE capes;

-- last_equipped_at is nulled when it equals first_seen at the millisecond ClickHouse stores, so a row is one
-- event or two exactly as the plan says.
CREATE UNLOGGED TABLE migrator.skin_adoptions AS
SELECT p.pid, a.skin_id AS id, a.first_seen,
       CASE WHEN date_trunc('milliseconds', a.last_equipped_at) = date_trunc('milliseconds', a.first_seen)
            THEN NULL ELSE a.last_equipped_at END AS last_equipped_at
FROM player_skin_adoptions a
JOIN migrator.pids p ON p.uuid = a.player_id;

CREATE UNLOGGED TABLE migrator.cape_adoptions AS
SELECT p.pid, a.cape_id AS id, a.first_seen,
       CASE WHEN date_trunc('milliseconds', a.last_equipped_at) = date_trunc('milliseconds', a.first_seen)
            THEN NULL ELSE a.last_equipped_at END AS last_equipped_at
FROM player_cape_adoptions a
JOIN migrator.pids p ON p.uuid = a.player_id;

-- initial: the name a player was first known by, at first_seen (or just before their earliest recorded change,
-- if that is earlier). change: a rename, which is what the name change counts and rankings count.
CREATE UNLOGGED TABLE migrator.name_events AS
SELECT p.pid,
       LEAST(p.first_seen, c.first_change_at - INTERVAL '1 millisecond') AS at,
       COALESCE(c.first_previous, p.username) AS name,
       1 AS initial,
       0 AS change
FROM players p
LEFT JOIN (
    SELECT player_id,
           min(timestamp) AS first_change_at,
           (array_agg(previous_username ORDER BY timestamp, id))[1] AS first_previous
    FROM username_change_events
    WHERE previous_username IS NOT NULL
    GROUP BY player_id
) c ON c.player_id = p.uuid
UNION ALL
SELECT p.pid, e.timestamp, e.new_username, 0, CASE WHEN e.previous_username IS NULL THEN 0 ELSE 1 END
FROM username_change_events e
JOIN migrator.pids p ON p.uuid = e.player_id;

CREATE UNLOGGED TABLE migrator.current_skin_owners AS
SELECT skin_id AS id, count(*) AS owners FROM migrator.pids GROUP BY skin_id;

CREATE UNLOGGED TABLE migrator.current_cape_owners AS
SELECT cape_id AS id, count(*) AS owners FROM migrator.pids WHERE cape_id IS NOT NULL GROUP BY cape_id;

CREATE UNLOGGED TABLE migrator.skin_firsts AS
SELECT s.id, p.pid, s.first_seen AS at
FROM skins s
JOIN migrator.pids p ON p.uuid = s.first_seen_using_player_id;

CREATE UNLOGGED TABLE migrator.cape_firsts AS
SELECT c.id, p.pid, c.first_seen AS at
FROM capes c
JOIN migrator.pids p ON p.uuid = c.first_seen_using_player_id;

-- Straight from the old adoption tables, not the drifting counter columns, so verification does not
-- share a join with the load. reequips counts the rows that become a second event.
CREATE UNLOGGED TABLE migrator.unique_skin_owners AS
SELECT skin_id AS id, count(*) AS owners,
       count(*) FILTER (WHERE last_equipped_at IS NOT NULL
                          AND date_trunc('milliseconds', last_equipped_at) <> date_trunc('milliseconds', first_seen)) AS reequips
FROM player_skin_adoptions
GROUP BY skin_id;

CREATE UNLOGGED TABLE migrator.unique_cape_owners AS
SELECT cape_id AS id, count(*) AS owners,
       count(*) FILTER (WHERE last_equipped_at IS NOT NULL
                          AND date_trunc('milliseconds', last_equipped_at) <> date_trunc('milliseconds', first_seen)) AS reequips
FROM player_cape_adoptions
GROUP BY cape_id;

CREATE UNLOGGED TABLE migrator.name_change_counts AS
SELECT p.pid, count(*) AS changes
FROM username_change_events e
JOIN migrator.pids p ON p.uuid = e.player_id
WHERE e.previous_username IS NOT NULL
GROUP BY p.pid;

-- Same list as VanillaSkinTextureIds.ALL; the trending ranking excludes these.
CREATE UNLOGGED TABLE migrator.vanilla_skins AS
SELECT id FROM skins WHERE texture_id = ANY (ARRAY[
    decode('31f477eb1a7beee631c2ca64d06f8f68fa93a3386d04452ab27f43acdf1b60cb', 'hex'),
    decode('a3bd16079f764cd541e072e888fe43885e711f98658323db0f9a6045da91ee7a', 'hex'),
    decode('46acd06e8483b176e8ea39fc12fe105eb3a2a4970f5100057e9d84d4b60bdfa7', 'hex'),
    decode('e5cdc3243b2153ab28a159861be643a4fc1e3c17d291cdd3e57a7f370ad676f3', 'hex'),
    decode('4c05ab9e07b3505dc3ec11370c3bdce5570ad2fb2b562e9b9dd9cf271f81aa44', 'hex'),
    decode('fece7017b1bb13926d1158864b283b8b930271f80a90482f174cca6a17e88236', 'hex'),
    decode('d5c4ee5ce20aed9e33e866c66caa37178606234b3721084bf01d13320fb2eb3f', 'hex'),
    decode('f5dddb41dcafef616e959c2817808e0be741c89ffbfed39134a13e75b811863d', 'hex'),
    decode('1a4af718455d4aab528e7a61f86fa25e6a369d1768dcb13f7df319a713eb810b', 'hex'),
    decode('6c160fbd16adbc4bff2409e70180d911002aebcfa811eb6ec3d1040761aea6dd', 'hex'),
    decode('90e75cd429ba6331cd210b9bd19399527ee3bab467b5a9f61cb8a27b177f6789', 'hex'),
    decode('b66bc80f002b10371e2fa23de6f230dd5e2f3affc2e15786f65bc9be4c6eb71a', 'hex'),
    decode('7cb3ba52ddd5cc82c0b050c3f920f87da36add80165846f479079663805433db', 'hex'),
    decode('eee522611005acf256dbd152e992c60c0bb7978cb0f3127807700e478ad97664', 'hex'),
    decode('226c617fde5b1ba569aa08bd2cb6fd84c93337532a872b3eb7bf66bdd5b395f8', 'hex'),
    decode('6ac6ca262d67bcfb3dbc924ba8215a18195497c780058a5749de674217721892', 'hex'),
    decode('daf3d88ccb38f11f74814e92053d92f7728ddb1a7955652a60e30cb27ae6659f', 'hex'),
    decode('1abc803022d8300ab7578b189294cce39622d9a404cdc00d3feacfdf45be6981', 'hex'),
    decode('dc0fcfaf2aa040a83dc0de4e56058d1bbb2ea40157501f3e7d15dc245e493095', 'hex'),
    decode('3b60a1f6d562f52aaebbf1434f1de147933a3affe0e764fa49ea057536623cd3', 'hex')
]);

-- What the backfill must produce, counted straight from the old tables.
CREATE UNLOGGED TABLE migrator.expected AS
SELECT
    (SELECT count(*) FROM migrator.pids) AS players,
    (SELECT sum(owners) FROM migrator.unique_skin_owners) AS skin_pairs,
    (SELECT sum(owners) FROM migrator.unique_cape_owners) AS cape_pairs,
    (SELECT sum(owners + reequips) FROM migrator.unique_skin_owners) AS skin_events,
    (SELECT sum(owners + reequips) FROM migrator.unique_cape_owners) AS cape_events,
    (SELECT count(*) FROM migrator.pids) + (SELECT count(*) FROM username_change_events) AS name_events,
    (SELECT count(*) FROM username_change_events WHERE previous_username IS NOT NULL) AS name_changes,
    (SELECT count(*) FROM migrator.unique_skin_owners) AS skins_with_owner,
    (SELECT count(*) FROM migrator.unique_cape_owners) AS capes_with_owner,
    (SELECT count(*) FROM migrator.unique_skin_owners WHERE owners > 1) AS ranked_skins,
    (SELECT count(*) FROM migrator.name_change_counts) AS ranked_name_changers,
    (SELECT count(*) FROM skins s JOIN migrator.pids p ON p.uuid = s.first_seen_using_player_id) AS skin_firsts,
    (SELECT count(*) FROM capes c JOIN migrator.pids p ON p.uuid = c.first_seen_using_player_id) AS cape_firsts,
    (SELECT count(*) FROM migrator.vanilla_skins) AS vanilla_skins;

ANALYZE migrator.expected;

DROP TABLE migrator.pids;
