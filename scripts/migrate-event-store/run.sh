#!/usr/bin/env bash
# Backfills the event store from the pre-V74 tables during the cutover maintenance window (plans/event-store-clickhouse.md,
# "Migration"). Run it after release N has applied V74 and the ClickHouse schema, with every job off.
#
#   run.sh [--reset]
#
# --reset empties every target and drops the scratch tables first, then runs the whole migration, so a failed or
# rejected run is retried with one command. Without it the run refuses to start if any target holds data.
#
# Environment (nothing has a default that could point at a real host):
#   PGHOST PGPORT PGUSER PGPASSWORD PGDATABASE   Postgres, as seen from this machine (libpq variables)
#   CLICKHOUSE_DATABASE                          ClickHouse database holding the event store schema
#   MIGRATE_CLICKHOUSE                           command that runs clickhouse-client against that server, e.g.
#                                                "clickhouse-client --host h --user u --password p" or
#                                                "docker exec -i <container> clickhouse-client --user u --password p"
#                                                (default: clickhouse-client, which reads CLICKHOUSE_* settings)
#   MIGRATE_PSQL                                 command that runs psql (default: psql)
#   MIGRATE_PG_PARALLEL_WORKERS                  parallel workers per Postgres join (default: 8); 0 when the server's
#                                                /dev/shm is too small for a parallel hash join
#   CH_PG_HOST CH_PG_PORT                        Postgres as seen from the ClickHouse server
#   CH_PG_USER CH_PG_PASSWORD CH_PG_DATABASE     credentials ClickHouse reads Postgres with; default to PGUSER,
#                                                PGPASSWORD and PGDATABASE. The password only ever travels on stdin, inside
#                                                the postgresql() calls ClickHouse masks in its logs, and is masked in
#                                                everything printed.
#
# Exit status: 0 when verification passed, 1 when it found a mismatch, 2 when a precondition or a step failed.

set -euo pipefail
umask 077

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
CLICKHOUSE_SCHEMA_DIR="$SCRIPT_DIR/../../src/main/resources/db/clickhouse"
LATEST_FLYWAY_VERSION=74

RESET=0
case "${1:-}" in
	"") ;;
	--reset) RESET=1 ;;
	*) echo "usage: run.sh [--reset]" >&2; exit 2 ;;
esac

: "${PGHOST:?PGHOST is required}"
: "${PGUSER:?PGUSER is required}"
: "${PGPASSWORD:?PGPASSWORD is required}"
: "${PGDATABASE:?PGDATABASE is required}"
: "${CLICKHOUSE_DATABASE:?CLICKHOUSE_DATABASE is required}"
: "${CH_PG_HOST:?CH_PG_HOST is required}"
CH_PG_PORT="${CH_PG_PORT:-5432}"
CH_PG_USER="${CH_PG_USER:-$PGUSER}"
CH_PG_PASSWORD="${CH_PG_PASSWORD:-$PGPASSWORD}"
CH_PG_DATABASE="${CH_PG_DATABASE:-$PGDATABASE}"
PARALLEL_WORKERS="${MIGRATE_PG_PARALLEL_WORKERS:-8}"
export PGPASSWORD

read -r -a CLICKHOUSE_COMMAND <<<"${MIGRATE_CLICKHOUSE:-clickhouse-client}"
read -r -a PSQL_COMMAND <<<"${MIGRATE_PSQL:-psql}"

# Long statements stream from Postgres for minutes before ClickHouse sees a row; the defaults would abort them.
CLICKHOUSE_OPTIONS=(
	--database "$CLICKHOUSE_DATABASE" --multiquery
	--receive_timeout 86400 --send_timeout 86400 --max_execution_time 0
	--external_storage_rw_timeout_sec 86400 --external_storage_connect_timeout_sec 60
)

TARGET_CLICKHOUSE_TABLES=(
	events skin_owners cape_owners skin_heads cape_heads skin_totals cape_totals skin_firsts cape_firsts player_name_changes
	stats_minutely stats_totals skin_equips_window vanilla_skins
)
RANKING_TABLES=(skin_ranking cape_ranking latest_skin_ranking name_change_ranking skin_trending_ranking)
STAGING_TABLES=(migrate_adoptions migrate_names migrate_events)

# Hides the Postgres password in the ClickHouse client's error output, which can quote the failing query.
mask() {
	local line
	while IFS= read -r line; do
		printf '%s\n' "${line//"$CH_PG_PASSWORD"/***}"
	done
}

clickhouse() {
	"${CLICKHOUSE_COMMAND[@]}" "${CLICKHOUSE_OPTIONS[@]}" "$@" 2> >(mask >&2)
}

clickhouse_value() {
	clickhouse --query "$1"
}

postgres() {
	"${PSQL_COMMAND[@]}" -X -q -v ON_ERROR_STOP=1 -v parallel_workers="$PARALLEL_WORKERS" "$@"
}

postgres_value() {
	"${PSQL_COMMAND[@]}" -X -q -A -t -v ON_ERROR_STOP=1 -c "$1"
}

fail() {
	echo "error: $*" >&2
	exit 2
}

elapsed_since() {
	awk -v start="$1" -v end="$EPOCHREALTIME" 'BEGIN { printf "%.1f", end - start }'
}

# Runs one phase and prints how long it took.
step() {
	local label=$1
	shift
	local started=$EPOCHREALTIME
	"$@"
	printf '%-44s %9ss\n' "$label" "$(elapsed_since "$started")"
}

run_postgres_file() {
	postgres "$@" -f "$SCRIPT_DIR/$FILE"
}

run_clickhouse_file() {
	with_postgres_source <"$SCRIPT_DIR/$FILE" | clickhouse
}

# Expands each postgresql(migrator_source, schema = 's', table = 't') into the positional form with the connection
# inline, because named collections need a grant the ClickHouse users Coolify creates don't have.
with_postgres_source() {
	MIGRATE_SOURCE_ADDRESS="$(escape "$CH_PG_HOST:$CH_PG_PORT")" MIGRATE_SOURCE_DATABASE="$(escape "$CH_PG_DATABASE")" \
		MIGRATE_SOURCE_USER="$(escape "$CH_PG_USER")" MIGRATE_SOURCE_PASSWORD="$(escape "$CH_PG_PASSWORD")" \
		perl -pe 's/postgresql\(migrator_source, schema = \x27(\w+)\x27, table = \x27(\w+)\x27\)/postgresql(\x27$ENV{MIGRATE_SOURCE_ADDRESS}\x27, \x27$ENV{MIGRATE_SOURCE_DATABASE}\x27, \x27$2\x27, \x27$ENV{MIGRATE_SOURCE_USER}\x27, \x27$ENV{MIGRATE_SOURCE_PASSWORD}\x27, \x27$1\x27)/g'
}

# Prints the row count of each ClickHouse table, so every step shows what it produced.
report_clickhouse_rows() {
	local table
	for table in "$@"; do
		printf '    %-28s %s rows\n' "$table" "$(clickhouse_value "SELECT count() FROM $table")"
	done
}

escape() {
	local value=${1//\\/\\\\}
	printf '%s' "${value//\'/\\\'}"
}

check_postgres_schema() {
	local version
	version=$(postgres_value "SELECT COALESCE(max(version::int), 0) FROM flyway_schema_history WHERE success")
	[ "$version" = "$LATEST_FLYWAY_VERSION" ] ||
		fail "the latest Flyway migration is V$version, expected V$LATEST_FLYWAY_VERSION"
	[ "$(postgres_value "SELECT count(*) FROM flyway_schema_history WHERE NOT success")" = 0 ] ||
		fail "flyway_schema_history has a failed migration"
}

check_clickhouse_schema() {
	local file version checksum applied_checksum applied_count=0
	for file in "$CLICKHOUSE_SCHEMA_DIR"/V*.sql; do
		version=$(basename "$file" | sed -E 's/^V([0-9]+)__.*/\1/')
		checksum=$(sha256sum "$file" | cut -d' ' -f1)
		applied_checksum=$(clickhouse_value "SELECT checksum FROM schema_migrations WHERE version = $version")
		[ "$applied_checksum" = "$checksum" ] ||
			fail "ClickHouse migration V$version is not applied with this release's checksum"
		applied_count=$((applied_count + 1))
	done
	[ "$(clickhouse_value "SELECT count() FROM schema_migrations")" = "$applied_count" ] ||
		fail "ClickHouse has applied migrations this release has no file for"
}

# Every target must be empty; refresh_sweep always has its one row from V74, which counts as empty at pass 1, cursor 0.
list_nonempty_targets() {
	local table rows
	for table in "${TARGET_CLICKHOUSE_TABLES[@]}"; do
		rows=$(clickhouse_value "SELECT count() FROM $table")
		[ "$rows" = 0 ] || echo "clickhouse $table: $rows rows"
	done
	postgres_value "
		SELECT name || ': ' || rows || ' rows' FROM (VALUES
			('postgres player_view_ips', (SELECT count(*) FROM player_view_ips)),
			('postgres player_monthly_views', (SELECT count(*) FROM player_monthly_views)),
			('postgres refresh_hot', (SELECT count(*) FROM refresh_hot)),
			('postgres refresh_sweep_checkpoints', (SELECT count(*) FROM refresh_sweep_checkpoints)),
			('postgres refresh_sweep (moved off pass 1, cursor 0)', (SELECT count(*) FROM refresh_sweep WHERE pass <> 1 OR cursor_pid <> 0))
		) AS targets(name, rows) WHERE rows > 0"
}

reset_targets() {
	local table
	for table in "${STAGING_TABLES[@]}"; do
		clickhouse_value "DROP TABLE IF EXISTS $table" >/dev/null
	done
	for table in "${TARGET_CLICKHOUSE_TABLES[@]}" "${RANKING_TABLES[@]}"; do
		clickhouse_value "TRUNCATE TABLE IF EXISTS $table" >/dev/null
	done
	postgres -c "DROP SCHEMA IF EXISTS migrator CASCADE" \
		-c "TRUNCATE player_view_ips, player_monthly_views, refresh_hot, refresh_sweep_checkpoints" \
		-c "UPDATE refresh_sweep SET cursor_pid = 0, pass = 1" \
		-c "ALTER TABLE event_outbox ALTER COLUMN id RESTART WITH 1"
}

restart_outbox_identity() {
	local last_event_id
	last_event_id=$(clickhouse_value "SELECT max(id) FROM events")
	[[ "$last_event_id" =~ ^[0-9]+$ ]] || fail "could not read the last event id: $last_event_id"
	postgres -c "ALTER TABLE event_outbox ALTER COLUMN id RESTART WITH $((last_event_id + 1))"
	echo "    event_outbox ids restart at $((last_event_id + 1))"
}

# Prints a verification result table and returns non-zero when any row has ok = 0, or when there are no rows at all.
print_verification() {
	local failures
	[ -s "$1" ] || { echo "    no verification rows were produced" >&2; return 1; }
	failures=$(awk -F'\t' '$4 == "0" { count++ } END { print count + 0 }' "$1")
	awk -F'\t' '{ printf "    %-4s %-52s expected %-14s actual %s\n", ($4 == "1" ? "ok" : "FAIL"), $1, $2, $3 }' "$1"
	[ "$failures" = 0 ]
}

# A failing verification query must fail the run: errors inside this function do not trigger set -e.
verify() {
	local results failed=0
	results=$(mktemp)
	if with_postgres_source <"$SCRIPT_DIR/90-verify-clickhouse.sql" | clickhouse >"$results"; then
		print_verification "$results" || failed=1
	else
		echo "    the ClickHouse verification query failed" >&2
		failed=1
	fi
	if postgres -A -t -F $'\t' -f "$SCRIPT_DIR/91-verify-postgres.sql" >"$results"; then
		print_verification "$results" || failed=1
	else
		echo "    the Postgres verification query failed" >&2
		failed=1
	fi
	rm -f "$results"
	return "$failed"
}

print_sizes() {
	clickhouse_value "
		SELECT table, formatReadableSize(sum(bytes_on_disk)) AS size, sum(rows) AS rows, count() AS parts
		FROM system.parts WHERE database = currentDatabase() AND active AND table NOT LIKE 'migrate\\_%'
		GROUP BY table ORDER BY sum(bytes_on_disk) DESC FORMAT PrettyCompactNoEscapes" | sed 's/^/    /'
}

# Scratch tables are dropped as soon as the last step that reads them is done: the migrator.* copies and the
# staging tables are each the size of a source table, and the disk has to hold the sources, the targets and these.
drop_postgres_scratch() {
	local table
	for table in "$@"; do
		postgres -c "DROP TABLE IF EXISTS migrator.$table"
	done
}

drop_clickhouse_staging() {
	local table
	for table in "$@"; do
		clickhouse_value "DROP TABLE IF EXISTS $table" >/dev/null
	done
}

cleanup_scratch() {
	local table
	for table in "${STAGING_TABLES[@]}"; do
		clickhouse_value "DROP TABLE IF EXISTS $table" >/dev/null
	done
	postgres -c "DROP SCHEMA IF EXISTS migrator CASCADE"
}


echo "== preconditions"
check_postgres_schema
check_clickhouse_schema
[ "$(postgres_value "SELECT count(*) FROM event_outbox")" = 0 ] ||
	fail "event_outbox is not empty: the relay or the app was writing during the window"
[ "$(echo "SELECT count() FROM postgresql(migrator_source, schema = 'public', table = 'flyway_schema_history')" |
	with_postgres_source | clickhouse)" -gt 0 ] ||
	fail "ClickHouse cannot read Postgres"

if [ "$RESET" = 1 ]; then
	step "reset" reset_targets
fi
nonempty=$(list_nonempty_targets)
if [ -n "$nonempty" ]; then
	echo "$nonempty" | sed 's/^/    /' >&2
	fail "targets are not empty; rerun with --reset to start over"
fi

STARTED=$EPOCHREALTIME
echo "== postgres"
FILE=10-postgres-state.sql step "10 views, refresh_hot, sweep" run_postgres_file --single-transaction
postgres_value "SELECT 'player_view_ips', count(*) FROM player_view_ips UNION ALL SELECT 'player_monthly_views', count(*) FROM player_monthly_views UNION ALL SELECT 'refresh_hot', count(*) FROM refresh_hot" |
	awk -F'|' '{ printf "    %-28s %s rows\n", $1, $2 }'
FILE=20-postgres-sources.sql step "20 flatten sources for ClickHouse" run_postgres_file

echo "== clickhouse"
FILE=30-clickhouse-stage-adoptions.sql step "30 stage adoptions" run_clickhouse_file
report_clickhouse_rows migrate_adoptions
drop_postgres_scratch skin_adoptions cape_adoptions
FILE=31-clickhouse-stage-names.sql step "31 stage names" run_clickhouse_file
report_clickhouse_rows migrate_names
drop_postgres_scratch name_events
FILE=40-clickhouse-events.sql step "40 events" run_clickhouse_file
report_clickhouse_rows events
drop_clickhouse_staging migrate_events
FILE=50-clickhouse-owners.sql step "50 owners, ordinals and heads" run_clickhouse_file
report_clickhouse_rows skin_owners cape_owners skin_heads cape_heads
FILE=51-clickhouse-totals-firsts.sql step "51 totals and firsts" run_clickhouse_file
report_clickhouse_rows skin_totals cape_totals skin_firsts cape_firsts
FILE=52-clickhouse-counters.sql step "52 name changes, stats, window, vanilla" run_clickhouse_file
report_clickhouse_rows player_name_changes stats_minutely stats_totals skin_equips_window vanilla_skins
drop_clickhouse_staging migrate_adoptions migrate_names
drop_postgres_scratch vanilla_skins
FILE=60-clickhouse-optimize.sql step "60 merge parts" run_clickhouse_file
FILE=61-clickhouse-rankings.sql step "61 refresh rankings" run_clickhouse_file
report_clickhouse_rows "${RANKING_TABLES[@]}"

echo "== sequence"
step "70 restart outbox identity" restart_outbox_identity

echo "== verification"
VERIFY_STARTED=$EPOCHREALTIME
if verify; then
	printf '%-44s %9ss\n' "90 verification" "$(elapsed_since "$VERIFY_STARTED")"
else
	printf '%-44s %9ss\n' "90 verification" "$(elapsed_since "$VERIFY_STARTED")"
	echo "verification FAILED; scratch data kept for inspection, rerun with --reset" >&2
	exit 1
fi

step "cleanup scratch tables" cleanup_scratch
echo "== sizes"
print_sizes
printf '%-44s %9ss\n' "total (excluding preconditions)" "$(elapsed_since "$STARTED")"
echo "verification passed"
