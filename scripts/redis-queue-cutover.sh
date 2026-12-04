#!/usr/bin/env bash
# One-way migration of the list + "-ids" set queues to Redis Streams.
# Run with the backend stopped, so nothing reads or writes the old keys mid-copy.
# Usage: REDIS_HOST=host REDIS_PORT=6379 REDIS_DB=0 REDISCLI_AUTH=password scripts/redis-queue-cutover.sh
set -euo pipefail

REDIS_HOST="${REDIS_HOST:?set REDIS_HOST}"
REDIS_PORT="${REDIS_PORT:-6379}"
REDIS_DB="${REDIS_DB:-0}"
CONSUMER_GROUP="workers"
QUEUES=("player-submit-queue" "legacy-skin-check-queue")

redis() {
	redis-cli --no-auth-warning -h "$REDIS_HOST" -p "$REDIS_PORT" -n "$REDIS_DB" "$@"
}

for queue in "${QUEUES[@]}"; do
	type="$(redis TYPE "$queue")"
	if [[ "$type" == "list" ]]; then
		moved=0
		redis DEL "${queue}.new" >/dev/null
		while IFS= read -r payload; do
			[[ -z "$payload" ]] && continue
			# Old entries carry no separate dedupe key: the player/texture id before the first comma was the key.
			dedupe_key="${payload%%,*}"
			redis SET "${queue}-ids:${dedupe_key}" 1 NX EX 86400 >/dev/null
			redis XADD "${queue}.new" '*' payload "$payload" key "$dedupe_key" >/dev/null
			moved=$((moved + 1))
		done < <(redis LRANGE "$queue" 0 -1)
		# RENAME replaces the list atomically, so a failure mid-run never loses the old entries.
		if [[ "$moved" -gt 0 ]]; then
			redis RENAME "${queue}.new" "$queue" >/dev/null
		else
			redis DEL "$queue" >/dev/null
		fi
		echo "$queue: moved $moved entries"
	elif [[ "$type" == "stream" ]]; then
		echo "$queue: already a stream, leaving entries as they are"
	else
		echo "$queue: nothing to migrate"
	fi

	redis XGROUP CREATE "$queue" "$CONSUMER_GROUP" 0 MKSTREAM 2>&1 | grep -v BUSYGROUP || true
	redis DEL "${queue}-ids" >/dev/null
done
