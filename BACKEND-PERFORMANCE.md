# Backend CPU handoff

Keep 1,000 players per chunk, 80 fetch workers, 240 requests/s ceiling, continuous scheduling, existing hot/cold shares and five-minute rankings. Reported baseline was ~18% of one core, ~14 s per chunk and ~12 s per rebuild. These are user observations. The refresh executor uses platform threads named player-refresh-worker-*. ForkJoinPool samples alone do not identify this job.

## Ranked work

1. Implemented. Bound name-change ranking writes to the 1,000 players reachable through PlayerService (50 pages of 20). Use changes descending then pid::text COLLATE "C" descending to match Redis at the cutoff. V79 indexes changes first. Verify with EXPLAIN (ANALYZE, BUFFERS) on realistic ties. Only consider a matching expression index if large ties dominate.
2. Profile the running JVM over a full refresh interval with JFR CPU and allocation sampling. Compare stacks inside and outside a rebuild. Track CPU seconds per 1,000 completed lookups, failures, throughput, due backlog, Redis bytes and rebuild duration. Identify ForkJoinPool callers before changing executors. Keep recordings private.
3. Incrementally maintain SKINS if its full scan dominates. SkinService exposes uncapped counts and deep pages. PopularSkins also needs every qualifying ID. CapeService reads every ranked cape. Never apply the player cap to either. Prototype a transactional dirty-ID table keyed by kind and ID with a version updated on each unique-owner change. Read absolute scores, handle threshold crossings and deletes, and acknowledge only matching versions after successful publication. Avoid a sequence high-water mark that can skip late commits. Measure write amplification and contention on popular IDs.
4. Preserve atomic visibility for deltas. Bound the patch size, stage changes separately and publish with the other rankings in one Dragonfly-compatible script declaring every key. Validate before writes. Fall back to a full staged rebuild on cold start, lost keys, truncation, oversized patches or divergence. Test concurrent changes during rebuild, crash before acknowledgement, replay, deletion and Redis flush. Keep full reconciliation available. Latest and trending must age out even with zero new events.
5. Benchmark a single seven-day equip scan for both trending windows. Group by skin and pid with max(at), then count per skin with a 24-hour filter and independent top-10,000 limits. Compare plans and temp spills against the two existing queries. Preserve vanilla exclusions, distinct players, cutoff ties and retention.
6. Profile Mojang HTTP and texture decoding. Replay sanitized fixtures including missing payloads, legacy accounts, slim skins and removed capes. Measure allocation per profile before changing JSON parsing. Verify cancellation and exactly-once player processing under slow requests.

## Existing local changes

PlayerRefreshJob distributes each chunk across bounded worker tasks. AdaptiveRateLimiter skips redundant setRate calls. RankingRepository encodes numeric ZADD batches directly. Local Dragonfly microbenchmark with 50 repeated writes of 5,000 members per round measured 343 to 186 caller bytes/row and 142 to 106 ms median over three warm rounds per path. This excludes Postgres and is not a production CPU estimate. No deployment performed.

Run targeted Maven tests with Docker available. Follow AGENTS.md and stop on Maven failure. Preserve unrelated working tree changes.

## Latest checkpoint

Start at item 2. RankingRebuilder now logs elapsed milliseconds for cleanup, skins, capes, names, latest, 24h, 7d and publish. Each ranking time includes both DB reads and Redis writes. The name-change cap assumes only the consumers in this repository. External consumers of ranking:name-changes would see at most 1,000 members.

Local PostgreSQL 18 experiment with 1,000,000 rows, changes = 1 + pid % 100 and the V79 index after VACUUM ANALYZE yielded an incremental sort over 10,001 index entries with zero heap fetches and 6.589 ms execution time. Real score distributions may differ. The cutoff test covers lexical 9 ahead of 80.

48 tests passed with this command. It covers scheduling and ranking integration but does not directly exercise the new worker loop under load.

    mvn -q -Dtest=RankingRepositoryTest,RankingRebuilderTest,RedisLeaderboardTest,AdaptiveRateLimiterTest,JobRunnerTest,PlayerRefreshQuotaTest,PlayerRefreshScheduleTest test

On-demand JFR tooling is implemented locally. See README.md for capture and retrieval. Deploy the image once before use. No production recording has been collected.
