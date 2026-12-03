# Queues, caches and render headers

Status: proposed. Independent of the event store; ships on its own.

## Queues

`RedisQueue` moves from a list plus a dedupe set to Redis Streams with a consumer group: `XADD` to enqueue,
`XREADGROUP` / `XACK` to consume, `XAUTOCLAIM` to pick up batches a crashed consumer left behind. Dedupe keys get a
per-key TTL instead of one set whose expiry every enqueue resets.

Affects `PlayerSubmitJob`, `LegacySkinCheckJob`, `PlayerSubmitService`, `LegacySkinCheckService`.

Cutover: a one-off step moves each queue's pending items from the old list into its stream (`LRANGE` → `XADD`),
creates the consumer groups, and deletes the old list and dedupe-set keys. The new code never reads the old keys.

Test: an unacknowledged batch is re-delivered after its consumer dies.

## Caches

The Guava caches in `StorageService` and `SkinService` move to Caffeine, leaving one cache library.

## Render headers

Content-addressed render and texture responses send `Cache-Control: public, max-age=31536000, immutable`, so the CDN
serves repeats. The in-process render caches shrink to a small hot set.
