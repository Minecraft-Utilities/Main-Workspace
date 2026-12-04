# Event store: Postgres for current state, ClickHouse for history and counts

Status: approved, ready to implement.

## Summary

The database is 52 GB, 41 GB of it player tables (prod, 2026-12-03):

| Table | Rows | Table + indexes |
|---|---|---|
| `players` | 73M | 15 GB |
| `player_skin_adoptions` | 82M | 14 GB |
| `player_refresh_state` | 73M | 11 GB |
| `skins` | 21M | 4.5 GB |
| `player_cape_adoptions` | 11.5M | 1.9 GB |
| `skin_current_owners` | 18M | 1.5 GB |

Migrations V52 to V68 all work around one problem: counts and rankings are mutable rows in the transactional
database, so they need triggers, delta tables, fold jobs and hourly rebuilds to avoid deadlocks. A single player
change can touch six tables.

After this change:

- **Postgres** holds current state only: players, skins, capes, refresh scheduling, monthly views, and a short-lived
  outbox.
- **ClickHouse** holds the history (skin, cape and name changes) and every count and ranking derived from it.
- A player change is one row update plus one outbox row per change. There are no triggers, shared counter rows, fold
  jobs or rebuilds.
- Every user-facing read is a key lookup or a one-page key range, at any page depth, with no cache in front.

## Data flow

```
request / refresh / submit
   │  one Postgres transaction
   ▼
players (current state)  +  event_outbox (what changed)
   │  EventRelayJob, every second, one batch at a time
   ▼
ClickHouse: events + every derived table, written together under one dedup token
   │  refreshable materialized views
   ▼
*_ranking snapshots
```

API reads go to ClickHouse for history, owners, counts and leaderboards, and to Postgres for current state. UUIDs and
usernames for a page of ClickHouse results come from one Postgres primary-key lookup of at most 50 rows.

## Events

Three kinds. Something is an event only if a feature needs its history.

| kind | Outbox payload | ClickHouse `value` | Written on |
|---|---|---|---|
| `skin` | `{"skinId", "previousSkinId"}` | skin id | creation, skin change |
| `cape` | `{"capeId", "previousCapeId"}` | cape id, NULL when removed | creation, cape change |
| `name` | `{"name", "initial"}` | the name | creation, name change |

- `previousSkinId` / `previousCapeId` are null on creation. `initial` is true for the name a player was created with.
- Every key is present on every event of its kind. The payloads are Java records under a sealed `EventPayload`
  interface, serialized with Jackson; `EventKind` is the source of truth for the codes.
- The previous ids and `initial` stay in the outbox: they're what the relay needs to compute counts, and only the
  writer knows them. The ClickHouse log keeps just the facts.

Not events, and why:

| Data | Where |
|---|---|
| Views | Postgres counter (see "Monthly views"): deduplicated, no history needed |
| Submitted UUIDs | `player_submissions`: a plain counter |
| Legacy flag | `players.legacy_account`: nothing reads its history |

## Postgres

### `players`

```sql
CREATE TABLE players (
	pid        BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
	uuid       UUID        NOT NULL UNIQUE,
	username   TEXT        NOT NULL,
	skin_id    BIGINT      NOT NULL REFERENCES skins (id),
	cape_id    BIGINT      REFERENCES capes (id),
	legacy_account BOOLEAN   NOT NULL,
	first_seen TIMESTAMPTZ NOT NULL
);
CREATE INDEX idx_players_username_upper ON players (upper(username) text_pattern_ops);
CREATE INDEX idx_players_skin_id ON players (skin_id);
CREATE INDEX idx_players_cape_id_not_null ON players (cape_id) WHERE cape_id IS NOT NULL;
```

- Reached by altering the existing table, not rebuilding it.
- `pid` replaces the 16-byte UUID everywhere else. The API still speaks UUIDs; `pid` never leaves the backend.
- `username` is `TEXT`: names aren't capped at 16 (V66), and a limit would only turn an odd name into a failed insert.

### `player_submissions`

```sql
CREATE TABLE player_submissions (
	pid   BIGINT PRIMARY KEY,
	uuids BIGINT NOT NULL
);
CREATE INDEX idx_player_submissions_rank ON player_submissions (uuids DESC, pid);
```

Only players who have submitted get a row (5 today). Replaces `players.submitted_uuids`.

### `event_outbox`

```sql
CREATE TABLE event_outbox (
	id      BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
	pid     BIGINT      NOT NULL,
	kind    SMALLINT    NOT NULL,
	payload JSONB       NOT NULL,
	at      TIMESTAMPTZ NOT NULL,
	batch   BIGINT
) WITH (autovacuum_vacuum_scale_factor = 0, autovacuum_vacuum_threshold = 1000);
CREATE INDEX idx_event_outbox_batch ON event_outbox (batch) WHERE batch IS NOT NULL;

CREATE SEQUENCE event_relay_batch_seq;
```

- Written in the same transaction as the current-state change, so both commit or neither does.
- Player creation uses `INSERT … ON CONFLICT DO NOTHING RETURNING` and writes events only for rows it actually
  inserted, so two concurrent creates of one UUID produce one set of events.
- `batch` is NULL until the relay claims the row; the partial index serves the relay's claim check and delete.
- Holds about a second of rows. The autovacuum settings keep the insert/delete churn from bloating it.
- Measured locally: JSONB adds about 0.7 µs per inserted row over typed columns, and claiming and reading a 50k batch
  cost the same either way.

### Monthly views

```sql
CREATE TABLE player_view_ips (
	pid        BIGINT      NOT NULL,
	ip_hash    BYTEA       NOT NULL,
	counted_at TIMESTAMPTZ NOT NULL,
	PRIMARY KEY (pid, ip_hash)
);
CREATE INDEX idx_player_view_ips_counted_at ON player_view_ips (counted_at);

CREATE TABLE player_monthly_views (
	pid   BIGINT  PRIMARY KEY,
	views INTEGER NOT NULL CHECK (views > 0)
);
CREATE INDEX idx_player_monthly_views_rank ON player_monthly_views (views DESC, pid);
```

A view counts once per IP per player per 30 days, as today. Prod counted 29 views in the last 30 days.

- **Count** (after the Turnstile check, one transaction):
  ```sql
  INSERT INTO player_view_ips (pid, ip_hash, counted_at) VALUES (:pid, :ip_hash, now())
  ON CONFLICT (pid, ip_hash) DO UPDATE SET counted_at = excluded.counted_at
  	WHERE player_view_ips.counted_at < now() - interval '30 days'
  RETURNING (xmax = 0) AS inserted;
  ```
  - No row returned: this IP already counted in the window. Nothing changes.
  - Inserted: `+1` on `player_monthly_views`, and `refresh_hot.viewed_until = now() + 30 days`.
  - Renewed an expired row the expiry job hadn't reached yet: the counter is unchanged, because one view leaves the
    window as another enters it. `viewed_until` is still extended.
- **Expire** (`MonthlyViewsExpiryJob`, every minute): delete rows older than 30 days in batches
  (`FOR UPDATE SKIP LOCKED`), decrement each player's counter by the rows deleted in the same transaction, and delete
  counters that reach 0. A concurrent renewal either holds the row lock first (the delete's recheck skips the row) or
  arrives after the delete (and inserts, `+1`), so the count stays exact.
- **Read**: a profile's count is a primary-key lookup. The leaderboard is a range on the rank index through
  `TableLeaderboard`, capped at the 50 pages the API serves. Both read the same row, so they always agree.
- IP hashes (raw 32-byte SHA-256) are deleted a minute after their 30 days end.

### Refresh scheduling

Replaces `player_refresh_state`, which holds a row for each of the 73M players (11 GB).

```sql
CREATE TABLE refresh_hot (
	pid             BIGINT PRIMARY KEY,
	change_count    DOUBLE PRECISION NOT NULL,
	observed_days   DOUBLE PRECISION NOT NULL,
	last_updated    TIMESTAMPTZ      NOT NULL,
	next_refresh_at TIMESTAMPTZ      NOT NULL,
	viewed_until    TIMESTAMPTZ
);
CREATE INDEX idx_refresh_hot_due ON refresh_hot (next_refresh_at);

CREATE TABLE refresh_sweep (
	id         SMALLINT PRIMARY KEY CHECK (id = 1),
	cursor_pid BIGINT  NOT NULL,
	pass       INTEGER NOT NULL
);

CREATE TABLE refresh_sweep_checkpoints (
	at         TIMESTAMPTZ PRIMARY KEY,
	pass       INTEGER NOT NULL,
	cursor_pid BIGINT  NOT NULL
);
```

- **Hot players** changed recently (Bayesian evidence ≥ `HOT_CHANGE_THRESHOLD`), were viewed in the last 30 days, or
  were just created. About 5% of players. They keep per-player intervals from the unchanged `PlayerRefreshSchedule`.
- **Cold players** have no row. A cursor sweeps `players` in `pid` order with whatever capacity the hot players leave.
  A change found by the sweep makes the player hot; a hot player whose evidence decays and whose `viewed_until` has
  passed is deleted and goes back to the sweep.
- **Each refresh run** takes the due hot players first and fills the rest of its chunk from the cursor. A cold check
  that finds a change inserts a `refresh_hot` row with one change observed over the time since the sweep last passed
  the player; a cold check that fails or finds nothing writes nothing. At the end of `players` the cursor goes back to
  0 and `pass` increments.
- **A view** inserts or updates the player's `refresh_hot` row with `viewed_until`, so a viewed cold player becomes hot.
- **"Last updated" for a cold player** is the oldest checkpoint of the current pass with `cursor_pid ≥ pid` (when the
  cursor passed them), else the last checkpoint of the previous pass. The sweep writes one checkpoint a minute and
  prunes those older than two passes.
- **Gate**: changes detected per 1000 checks on the bench must match today's before this ships.
- **Popular-skin prior**: V74 drops `skins.unique_owners`. On real data, wearing a popular skin is worth about a 6× difference in
  change rate, so per-player priors need it. The scheduler holds the set of popular skin ids in memory, reloaded every few
  minutes from ClickHouse `skin_totals` (`unique_owners` at or above a threshold). The last loaded set is kept while
  ClickHouse is unavailable. There is no Postgres column, so no 66M-row update and no join in the claim queries. The cape
  signal needs nothing extra: it is `players.cape_id IS NOT NULL`.
  `RefreshPrior` turns the two signals into the per-player multiplier (cape 4.27 / none 1.0, popular skin 0.15 / other
  0.95) divided by `mc-utils.player-refresh.prior.mean-multiplier` (default 1.05, the measured mean of the raw
  multiplier on a 2% prod sample: 12.9% capes, 34% popular skins, anti-correlated), so the average player gets 1.0.
  `PlayerRefreshSchedule` stays pure math and takes the multiplier.
- **Refresh check log**: every check appends a row to ClickHouse `refresh_checks (pid, at, changed, since_last_s)`, kept
  90 days (`TTL at + INTERVAL 90 DAY`). `since_last_s` is `Nullable(UInt32)`: real seconds since the previous check for a
  hot player, NULL for a cold one, whose last check is only derived from the sweep checkpoint. Checks queue in memory
  (500k cap) and `RefreshCheckFlushJob` writes them in batches every `mc-utils.player-refresh.check-log.flush-interval`
  (default 30s; inserts are synchronous, so each flush is one part). Rows dropped on a full queue or a failed insert
  are counted in `refresh_checks_dropped_total{reason="queue_full|insert_failed"}`.

### `skins` / `capes`

Drop `unique_owners`, `current_owners`, `idx_skins_unique_owners_id` and `first_seen_using_player_id`. Counts and
first owners come from ClickHouse.

### Removed

`player_skin_adoptions`, `player_cape_adoptions`, `username_change_events`, `player_refresh_state`,
`skin_current_owners`, `skin_trending`, `counter_deltas`, `player_view_events`, the old `player_monthly_views`,
`player_name_change_counts`, the `owner_counter` enum, and every trigger and function from V2, V52, V56, V59, V60, V63,
V64 and V68.

## ClickHouse

Version 26.8 LTS, the same image locally and in prod. Schema in `src/main/resources/db/clickhouse` as `V<n>__<description>.sql`, applied at startup by
`ClickHouseMigrator`. Flyway and Liquibase have no ClickHouse support for the versions Boot 4.2 ships, and ClickHouse
DDL isn't transactional, so a small runner does the job:

- Files apply in version order; each is recorded in `schema_migrations` with a SHA-256 checksum.
- An edited applied file, a missing applied file, or a duplicate version fails startup.
- A Postgres advisory lock serialises two instances starting at once.
- Statements must be idempotent (`IF NOT EXISTS`), so rerunning a file that failed halfway completes it.

### `events`

```sql
CREATE TABLE events (
	id    UInt64,
	pid   UInt64,
	kind  Enum8('skin' = 1, 'cape' = 2, 'name' = 3),
	value Variant(Int64, String),
	at    DateTime64(3, 'UTC')
)
ENGINE = MergeTree
ORDER BY (pid, kind, at, id);
```

- Every row has the same five columns. `value` is a typed union: `value.Int64` for skin and cape ids, `value.String`
  for names, NULL for a removed cape.
- History reads are a key range on `(pid, kind)`, and the previous value is the row before (`lagInFrame`). Measured
  locally at 30M rows: 2 ms p99, the same as separate typed columns.
- Nothing derived lives here.

### Derived tables

All written by the relay, in the same batch as `events`.

| Table | Engine, order | Holds | Serves |
|---|---|---|---|
| `skin_owners`, `cape_owners` | `MergeTree (id, ordinal)`, projection `by_pair (id, pid)` | one row per (cosmetic, player) pair with its ordinal | owner pages; the relay's "new pair?" check |
| `skin_totals`, `cape_totals` | `SummingMergeTree (id)` | `unique_owners`, `current_owners` deltas | owner counts; Top skins and capes |
| `skin_firsts`, `cape_firsts` | `MergeTree (id)` | first owner and time | "first seen by"; Latest skins |
| `player_name_changes` | `SummingMergeTree (pid)` | +1 per name change | Name changes leaderboard |
| `stats_minutely` | `SummingMergeTree (minute)` | new players, skins, capes, name changes per minute | players/skins per second |
| `stats_totals` | `SummingMergeTree (key)` | the same counters, all time | stats totals |
| `skin_equips_window` | `MergeTree (skin_id, pid)`, TTL 8 days | recent skin events | trending |

- **Ordinals** number a cosmetic's owners 1..n in discovery order, so any owner page is a 24-row `ordinal` range,
  page 1 or page 100,000. Today the deepest page of the largest skin (2.95M owners) sorts and offsets millions of rows.
- **Totals** are deltas: a new pair adds 1 to `unique_owners`; an event adds 1 to `current_owners` for the new
  cosmetic and subtracts 1 from the previous one. Reads `sum()` the handful of unmerged rows for one id.
- **Firsts** get a row when the relay assigns ordinal 1.

### Rankings

Top skins, top capes, name changes and latest skins are Redis sorted sets (`ranking:skins`, `ranking:capes`,
`ranking:name-changes`, `ranking:latest-skins`) that the relay updates per batch with one Lua script. A per-batch
marker makes a replay a no-op, and a missing `ranking:built` sentinel triggers a one-time rebuild from ClickHouse.
`RedisLeaderboard` serves them.

Trending is a refreshable materialized view, `(rank UInt32, id, value)` ordered by `rank`. A refresh replaces the
table atomically.

| Table | Refresh | Source |
|---|---|---|
| `skin_trending_24h_ranking` | 1 hour | `skin_equips_window`, last 24 hours, `uniqExact(pid)`, excluding `vanilla_skins`, top 10000 |
| `skin_trending_7d_ranking` | 1 hour | same, last 7 days |

- `rank = row_number() OVER (ORDER BY value DESC, id)`, so ties have a fixed order and pages don't shuffle.
- A page is `rank BETWEEN :from AND :to`, the total is `max(rank)`, and a rank lookup uses the projection.
  `ClickHouseLeaderboard` serves trending.
- Each refresh must finish in under a quarter of its interval at prod scale on the bench.
- `vanilla_skins` is a small table seeded by migration.

### Table settings

On every table the relay writes:

- `fsync_after_insert = 1`, `fsync_part_directory = 1`: the outbox rows are deleted once ClickHouse acknowledges, so
  an acknowledged insert must survive power loss.
- `non_replicated_deduplication_window = 1000`: a resent batch is dropped by its token.
- `index_granularity = 1024` on serving tables (final value from the bench), and no `PARTITION BY`, so each batch is
  one part per table.

## Relay (`EventRelayJob`)

Runs every second; loops without sleeping while batches come back full.

### One batch

1. **Claim** (Postgres, own transaction). If a claimed batch exists, a previous run died mid-batch: take the lowest
   one as it is. Otherwise take `nextval('event_relay_batch_seq')` once and set it as `batch` on the oldest unclaimed
   rows, up to 50,000. The batch's contents are now fixed, so a retry sends exactly the same rows.
2. **Read** the batch ordered by `id` and decode the payloads.
3. **Look up** in ClickHouse, for the batch's skins and capes: which pairs already exist (`by_pair`, only rows with
   `batch < :batch`) and each one's highest ordinal (same filter). Keys go inline as arrays with
   `max_query_size = 16777216`.
4. **Compute** every row for every table (`RelayBatchBuilder`, a pure function):
   - A pair is new if it isn't in ClickHouse and this is its lowest event id in the batch. New pairs get the next
     ordinals in event-id order; ordinal 1 also writes a first-owner row.
   - Totals: new pairs, plus `+1` new / `−1` previous for current owners.
   - Counters from `initial` names, ordinal-1 assignments and non-initial names.
5. **Insert** with `insert_deduplication_token = 'batch-<n>'` and `async_insert = 0`, in this order:
   1. `events`, `skin_equips_window`, `player_name_changes`
   2. owners, firsts, `stats_minutely`, `stats_totals`
   3. `skin_totals`, `cape_totals`
6. **Delete** the batch from the outbox.

### Why a retry is exact

- Each insert is one block, so a batch is either fully in a table or not at all.
- Everything the relay reads is filtered to `batch < :batch`, so a partly written earlier attempt doesn't change the
  result: the retry computes identical rows, the token drops the tables that already have them, and the rest are
  written. The relay never reads the totals.

### One relay at a time

The relay holds a session advisory lock on a dedicated Postgres connection (not from Hikari) for the whole run, and
checks the connection before each insert. If the connection drops, the lock is gone, so the run aborts and the next
one resumes the claimed batch. Two containers during a deploy never relay at once.

### Failure behaviour

- **Uncommitted rows** are invisible to the claim and land in a later batch; there's no cursor to skip past them.
- **ClickHouse down**: writes continue and the outbox grows, then drains. ClickHouse reads return 503. The app doesn't
  start without ClickHouse, because its schema migrations run at startup.
- **Lag**: about a second for history, owner counts and pages; the refresh interval for rankings.

The relay is exact by construction, so there's no recurring cross-store check. The migration script's count-and-total
verification is the only one.

## Reads

Targets are p99 ClickHouse server time on the uncached path, at prod scale.

| Read | Source | Target |
|---|---|---|
| A player's skin, cape or name history | `events` | 5 ms |
| A skin's or cape's owner counts, first owner | totals, firsts | 2 ms |
| Owner page, newest or oldest, any depth | owners | 5 ms |
| Leaderboard page, any depth, and total | rankings | 5 ms |
| A rank | ranking projection | 2 ms |
| Stats totals, per-second rates | `stats_totals`, last 60 rows of `stats_minutely` | 2 ms |
| Monthly views, Submitted UUIDs | Postgres primary key / index range | 2 ms |

No cache hides a slow path:

- This plan adds no data caches.
- `mc-utils.cache.enabled` (new master switch in the existing tree, default `true`) turns every cache off: Spring
  caches become a `NoOpCacheManager`, and the manual caches get size 0. Latency tests and bench runs set it `false`.
- The refresh bench must hold its throughput with the `skinByTextureId` / `capeByTextureId` caches off.

## Code changes

### New

| Path | Purpose |
|---|---|
| `config/ClickHouseConfig.java` | `client-v2` for inserts and reads, timeouts; the `Client` bean is only handed out after `ClickHouseMigrator` has run |
| `event/EventKind.java`, `event/EventPayload.java` (`SkinPayload`, `CapePayload`, `NamePayload`) | event model |
| `event/EventOutboxRepository.java` | batched insert in the caller's transaction; claim, read, delete |
| `event/RelayBatchBuilder.java` | batch + looked-up state → rows for every table |
| `job/impl/EventRelayJob.java` | relay |
| `job/impl/MonthlyViewsExpiryJob.java`, `repository/postgres/PlayerViewRepository.java` | monthly views |
| `repository/clickhouse/PlayerHistoryRepository.java` | skin, cape and name history |
| `repository/clickhouse/OwnerRepository.java` | owner pages, counts, first owner |
| `repository/clickhouse/StatsRepository.java` | totals and per-second rates |
| `leaderboard/ClickHouseLeaderboard.java` | Top skins, Top capes, Latest skins, Trending, Name changes |
| `repository/postgres/RefreshHotRepository.java`, `RefreshSweepRepository.java` | refresh scheduling |
| `repository/postgres/PlayerIdRepository.java` | `pid` ⇄ uuid and username for a page of results |

### Rewritten

- `PlayerService`: create and update write current state plus outbox rows; history reads from ClickHouse;
  `getPlayer` reads monthly views by primary key and checks `refresh_hot.viewed_until`.
- `PlayerCreateRepository`: `ON CONFLICT DO NOTHING RETURNING`, outbox rows for inserted players only.
- `PlayerRefreshJob`, `PlayerRefreshRepository`: viewed, then hot, then the sweep.
- `SkinService`, `CapeService`: owner counts, pages and first owner from ClickHouse.
- `StatisticsService` and the `Tracked*Metric`s: read `StatsRepository`; the startup `count(*)`, in-memory counters
  and sampling loop go.
- `PlayerViewService`: counts views as described above.
- `PlayerSubmitService`, `SubmittedUuidsLeaderboard`, `TopSubmittedPlayersMetric`: `player_submissions`.
- `MonthlyViewsLeaderboard`: `TableLeaderboard` over `player_monthly_views`.
- The name-changes page prefills from `GET /players/name-changes`, which reads the capped Redis list `recent:name-changes` (newest 50, pushed wherever `/ws/name-changes` broadcasts).

### Deleted

The adoption, username event, current owners, trending, view event and refresh state rows and repositories;
`OwnerCountRepository`, `OwnerCountFoldJob`, `SkinTrendingRebuildJob`, `MonthlyViewsRebuildJob`;
the Postgres-backed `PlayerService.getRecentNameChanges`.

### Configuration

```yaml
mc-utils:
  clickhouse:
    url: "http://127.0.0.1:8123"
    database: "mcutils"
    username: "mcutils"
    password: "mcutils"
  event-relay:
    batch-size: 50000
  cache:
    enabled: true
  jobs:
    event-relay:
      enabled: true
    monthly-views-expiry:
      enabled: true
```

The `player-views-rebuild`, `skin-trending-rebuild` and `owner-count-fold` jobs are removed.

### Infrastructure

- Local: the `clickhouse` service in `docker-compose.yml` (user and password `mcutils`, ports 8123 and 9000).
- Prod: the `ClickHouse` Coolify service in the McUtils project on `hl-coolify-worker`, reachable on the `coolify`
  network as `clickhouse-3nirceuiwqgby29zflbakccn:8123`, password in `SERVICE_PASSWORD_CLICKHOUSE`.
- Both mount `docker/clickhouse/disable-logs.xml`, which turns off every system log table and file logging.
- `benchmark/docker-compose.yml` gets the same service.

### Dependencies

`com.clickhouse:client-v2`, and `org.testcontainers:testcontainers-junit-jupiter` and
`testcontainers-postgresql` (test scope).

## Migration

One cutover, one direction. Release N contains only the new code; nothing in it reads the old tables. Flyway changes
the schema, and a one-off migrator moves the data during a maintenance window.

### `V74` (release N; `V73` creates the outbox)

- Drop the old triggers and functions, and the old tables' foreign keys to `players`. The old tables stay where they
  are, untouched, until `V75`.
- `players`: add `pid` as an identity column (one table rewrite), move the primary key to it (`uuid` stays unique),
  change `username` to `TEXT`.
- Create `player_submissions` from `submitted_uuids > 0`, then drop that column and its index.
- `skins` / `capes`: drop the count columns and their index. `first_seen_using_player_id` stays until `V75` for the
  migrator.
- Rename the old `player_monthly_views` out of the way and create the new tables empty.

### Migrator (`scripts/migrate-event-store/`)

`run.sh` and numbered SQL files, run by hand with `psql` and `clickhouse-client`. ClickHouse reads Postgres through
the `postgresql()` table function, using a temporary named collection built from environment variables so
credentials stay out of the repo and the query logs.

It refuses to start unless `V74` is the latest migration, the ClickHouse schema is current, and every target table is
empty. `--reset` empties the targets for a clean retry. Each step prints its duration and row count.

1. **Postgres**, one transaction:
   - `player_view_ips` and `player_monthly_views` from the last 30 days of `player_view_events`.
   - `refresh_hot` from refresh state over the hot threshold or viewed in the last 30 days.
   - `refresh_sweep` starting at pass 1, cursor 0.
2. **`events`**:
   - Adoptions become `skin` / `cape` events at `first_seen`, plus one at `last_equipped_at` when it differs.
   - Username changes become `name` events. Each player also gets a first name at `first_seen`: their earliest
     previous username, or their current one.
   - Ids are assigned `1..n` in time order.
3. **Derived tables**, as batch 0, by the same rules as the relay:
   - Owners: ordinals by `(first_seen, pid)`.
   - Totals: counts from the owners, and current owners from `players`.
   - Firsts from `first_seen_using_player_id`.
   - Counters and the trending window from `events`.
   - Then one forced refresh of every ranking.
4. **Sequence**: restart the outbox identity at `max(events.id) + 1`.
5. **Verify**: exit non-zero on any mismatch.
   - Unique owners per skin and cape, against distinct players in the old adoption tables (not the drifting counter
     columns).
   - Current owners, against `players`.
   - Name change counts, first owners, monthly views.

### `V75` (release N+1)

Drop the old tables and `first_seen_using_player_id`, and delete the migrator.

### Procedure

1. Rehearse on a clone of the bench database; record each step's time and the table sizes before and after.
2. Maintenance mode on (Coolify), all jobs off, snapshot the Postgres VM.
3. Deploy release N (`V74` and the ClickHouse schema run at startup).
4. Run the migrator until verification passes.
5. Jobs on, maintenance off, confirm relay lag stays under 5 seconds.

Rollback before step 5: restore the snapshot, redeploy the previous release, recreate the ClickHouse database.

Old adoptions only recorded first-seen and last-equipped times, so equips in between can't be recovered.

### Restores

After `V75` the history exists only in ClickHouse, which is on a different VM from Postgres. Restore both VMs from
the same point in time. After a restore, keep the relay off and check ClickHouse against Postgres; if it is
behind, rebuild the affected totals with the statements in `scripts/clickhouse-rebuild/` (also used to add a new
derived table later).

## Observability

Through `MetricService`:

- Relay: outbox size and oldest row age, batch size and duration, failures.
- Freshness: ClickHouse query latency per repository, ranking refresh duration and staleness (`system.view_refreshes`).
- Scheduling: monthly views expired per run, sweep pass progress, hot set size, promotions and demotions.

## Tests

Testcontainers with Postgres and ClickHouse.

- **Relay**
  - A transaction holding a lower id commits after a higher one.
  - A crash after each insert step leaves every table identical to a clean run after the retry.
  - Duplicate pairs in one batch; a pair first seen in an earlier batch.
  - Two relays at once, and a relay whose lock connection drops: no batch is applied twice.
  - ClickHouse unavailable: the outbox grows, then drains.
  - Concurrent creates of one UUID: one player, one set of events.
  - A skin whose first two owners are in the same batch: one first-owner row, one stats increment.
  - Every payload round-trips through JSONB; an unknown kind fails the batch.
- **`RelayBatchBuilder`** (unit): ordinals, new pairs, deltas, cape removal, re-equipping a previous skin.
- **Monthly views**
  - A repeat view inside 30 days doesn't count.
  - A view after expiry counts once, whether or not the expiry job ran first.
  - Expiry racing a renewal keeps the counter exact.
- **Scheduling**: sweep order, promotion, demotion, new players start hot, "last updated" from checkpoints.
- **Reads**: history, owner pages both ways, every leaderboard, stats. At bench scale with caches off, every read
  meets its target at the deepest page.
- **Migrator**: from a `V72` database seeded with old-schema fixtures, `V74` then `run.sh` exits 0 with the expected
  contents; a corrupted fixture makes verification fail.

Also update `PlayerNameChangeBroadcastTest` and the benchmark's `seed.sh`, `sql/*` and `run-app.sh` (which sets
`mc-utils.cache.enabled=false`).

## Delivery

Each step is one commit with its tests.

1. ClickHouse config, `ClickHouseMigrator` and the `events` table.
2. Outbox, `EventRelayJob`, relay tests.
3. Derived tables, `RelayBatchBuilder`, rankings, read repositories, `ClickHouseLeaderboard`.
4. Service rewrites and deletion of the replaced code.
5. Refresh scheduling and monthly views.
6. `V74`, the migrator, and the bench rehearsal.
7. Prod cutover, then `V75`.

## Decisions

- The `pom.xml` additions are approved.
- The lag described under "Failure behaviour" is acceptable.
- The maintenance window may take hours but not days; the rehearsal must show that.
- Cold players are swept, not scheduled individually. A change found by the sweep, or a profile view, makes the
  player hot again. Shipping is gated on the bench detection rate matching today's.
