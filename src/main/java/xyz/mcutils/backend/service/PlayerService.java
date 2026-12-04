package xyz.mcutils.backend.service;

import xyz.mcutils.backend.common.PlayerRefreshSchedule;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import xyz.mcutils.backend.Main;
import xyz.mcutils.backend.common.CoalescingLoader;
import xyz.mcutils.backend.common.Tuple;
import xyz.mcutils.backend.common.UUIDUtils;
import xyz.mcutils.backend.event.EventOutboxRepository;
import xyz.mcutils.backend.event.EventPayload.CapePayload;
import xyz.mcutils.backend.event.EventPayload.NamePayload;
import xyz.mcutils.backend.event.EventPayload.SkinPayload;
import xyz.mcutils.backend.event.OutboxEvent;
import xyz.mcutils.backend.exception.impl.NotFoundException;
import xyz.mcutils.backend.metric.impl.player.AccountsUpdatedMetric;
import xyz.mcutils.backend.metric.impl.player.PlayerChangesDetectedMetric;
import xyz.mcutils.backend.metric.impl.player.PlayerRefreshMetric;
import xyz.mcutils.backend.metric.impl.player.PlayersCreatedMetric;
import xyz.mcutils.backend.model.domain.cape.impl.VanillaCape;
import xyz.mcutils.backend.model.domain.player.BasicPlayer;
import xyz.mcutils.backend.model.domain.player.FullPlayer;
import xyz.mcutils.backend.model.domain.player.PlayerOwnerCounts;
import xyz.mcutils.backend.model.domain.player.history.RecentUsernameChange;
import xyz.mcutils.backend.model.domain.player.history.UsernameHistory;
import xyz.mcutils.backend.model.domain.skin.Skin;
import xyz.mcutils.backend.model.persistence.postgres.*;
import xyz.mcutils.backend.model.token.mojang.CapeTextureToken;
import xyz.mcutils.backend.model.token.mojang.MojangProfileToken;
import xyz.mcutils.backend.model.token.mojang.MojangUsernameToUuidToken;
import xyz.mcutils.backend.model.token.mojang.SkinTextureToken;
import xyz.mcutils.backend.repository.clickhouse.CosmeticFamily;
import xyz.mcutils.backend.repository.clickhouse.OwnerRepository;
import xyz.mcutils.backend.repository.clickhouse.PlayerHistoryRepository;
import xyz.mcutils.backend.repository.clickhouse.PlayerHistoryRepository.Change;
import xyz.mcutils.backend.repository.postgres.PlayerIdRepository;
import xyz.mcutils.backend.repository.postgres.PlayerIdRepository.PlayerIdentity;
import xyz.mcutils.backend.repository.postgres.PlayerCreateRepository;
import xyz.mcutils.backend.repository.postgres.PlayerRefreshRepository;
import xyz.mcutils.backend.repository.postgres.PlayerRefreshRepository.DuePlayer;
import xyz.mcutils.backend.repository.postgres.RefreshHotRepository;
import xyz.mcutils.backend.repository.postgres.RefreshHotRepository.HotState;
import xyz.mcutils.backend.repository.postgres.RefreshHotRepository.ScheduleUpdate;
import xyz.mcutils.backend.common.AdaptiveRateLimiter;
import xyz.mcutils.backend.common.Pagination;
import xyz.mcutils.backend.exception.impl.BadRequestException;
import xyz.mcutils.backend.leaderboard.Leaderboard;
import xyz.mcutils.backend.leaderboard.impl.player.PlayerListEntry;
import xyz.mcutils.backend.leaderboard.impl.player.submitteduuids.SubmittedUuidsLeaderboard;
import xyz.mcutils.backend.repository.postgres.PlayerRepository;
import xyz.mcutils.backend.repository.postgres.PlayerSubmissionRepository;
import xyz.mcutils.backend.repository.postgres.PreviousUsernameCheckRepository;
import xyz.mcutils.backend.repository.redis.RecentNameChangeRepository;
import xyz.mcutils.backend.websocket.WebSocketManager;
import xyz.mcutils.backend.websocket.impl.NameChangeWebSocket;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Service
@Slf4j
public class PlayerService {
    private static final int MAX_PLAYER_SEARCH_RESULTS = 5;
    private static final int PLAYERS_PER_PAGE = 20;
    private static final int MAX_PAGES = 50;
    /**
     * Mojang holds a released name for 37 days, so only after that can it describe a different account.
     */
    private static final Duration PREVIOUS_USERNAME_DELAY = Duration.ofDays(37);
    /**
     * Max concurrent per-player refresh transactions (each uses REQUIRES_NEW + row lock).
     * Keep well below {@code spring.datasource.hikari.maximum-pool-size} to leave connections
     * for API traffic, submit queue, and skin/cape resolution during prepare.
     */
    private final Semaphore persistSemaphore;

    public static PlayerService INSTANCE;
    private final MojangService mojangService;
    private final SkinService skinService;
    private final CapeService capeService;
    private final PlayerRepository playerRepository;
    private final PlayerHistoryRepository playerHistoryRepository;
    private final OwnerRepository ownerRepository;
    private final PlayerRefreshRepository playerRefreshRepository;
    private final RefreshHotRepository refreshHotRepository;
    private final PlayerCreateRepository playerCreateRepository;
    private final EventOutboxRepository eventOutboxRepository;
    private final SubmittedUuidsLeaderboard submittedUuidsLeaderboard;
    private final PlayerIdRepository playerIdRepository;
    private final PlayerSubmissionRepository playerSubmissionRepository;
    private final PreviousUsernameCheckRepository previousUsernameCheckRepository;
    private final RecentNameChangeRepository recentNameChangeRepository;
    private final RefreshPrior refreshPrior;
    private final RefreshCheckLog refreshCheckLog;
    private final PlayerService self;
    private final AdaptiveRateLimiter lookupRateLimiter;
    private final AdaptiveRateLimiter onDemandRefreshRateLimiter;

    // A stale player stays stale until its refresh lands; without this every view in that window starts another Mojang call.
    private final Set<UUID> refreshesInFlight = ConcurrentHashMap.newKeySet();
    private final CoalescingLoader<String, PlayerRow> playerLoader = new CoalescingLoader<>(Runnable::run);

    public PlayerService(MojangService mojangService, SkinService skinService, CapeService capeService,
                         PlayerRepository playerRepository, PlayerHistoryRepository playerHistoryRepository,
                         OwnerRepository ownerRepository,
                         PlayerRefreshRepository playerRefreshRepository, RefreshHotRepository refreshHotRepository,
                         SubmittedUuidsLeaderboard submittedUuidsLeaderboard,
                         PlayerCreateRepository playerCreateRepository,
                         EventOutboxRepository eventOutboxRepository,
                         PlayerIdRepository playerIdRepository,
                         PlayerSubmissionRepository playerSubmissionRepository,
                         PreviousUsernameCheckRepository previousUsernameCheckRepository,
                         RecentNameChangeRepository recentNameChangeRepository,
                         RefreshPrior refreshPrior, RefreshCheckLog refreshCheckLog,
                         @Lazy PlayerService self,
                         @Value("${mc-utils.player-refresh.concurrent-persists:64}") int concurrentPersists,
                         @Value("${mc-utils.player-lookup.requests-per-second:240}") double lookupRequestsPerSecond,
                         @Value("${mc-utils.player-on-demand-refresh.requests-per-second:240}") double onDemandRefreshRequestsPerSecond) {
        this.mojangService = mojangService;
        this.skinService = skinService;
        this.capeService = capeService;
        this.playerRepository = playerRepository;
        this.playerHistoryRepository = playerHistoryRepository;
        this.ownerRepository = ownerRepository;
        this.playerRefreshRepository = playerRefreshRepository;
        this.refreshHotRepository = refreshHotRepository;
        this.submittedUuidsLeaderboard = submittedUuidsLeaderboard;
        this.playerCreateRepository = playerCreateRepository;
        this.eventOutboxRepository = eventOutboxRepository;
        this.playerIdRepository = playerIdRepository;
        this.playerSubmissionRepository = playerSubmissionRepository;
        this.previousUsernameCheckRepository = previousUsernameCheckRepository;
        this.recentNameChangeRepository = recentNameChangeRepository;
        this.refreshPrior = refreshPrior;
        this.refreshCheckLog = refreshCheckLog;
        this.self = self;
        this.persistSemaphore = new Semaphore(concurrentPersists);
        this.lookupRateLimiter = new AdaptiveRateLimiter("player-lookup", lookupRequestsPerSecond);
        this.onDemandRefreshRateLimiter = new AdaptiveRateLimiter("player-on-demand-refresh", onDemandRefreshRequestsPerSecond);
    }

    @PostConstruct
    public void init() {
        INSTANCE = this;
    }

    public PlayerRow getPlayer(String query) {
        return playerLoader.get(query, () -> {
            boolean isUsername = !UUIDUtils.isUuid(query);
            UUID parsedUuid = isUsername ? null : UUIDUtils.parseUuid(query);
            Optional<PlayerRow> optionalPlayerRow = isUsername ? this.playerRepository.findByUsernameIgnoreCase(query) : this.playerRepository.findByUuid(parsedUuid);
            if (optionalPlayerRow.isEmpty()) {
                UUID uuid = parsedUuid;
                if (isUsername) {
                    MojangUsernameToUuidToken mojangUsernameToUuid = this.mojangService.getUuidFromUsername(query, this.lookupRateLimiter);
                    if (mojangUsernameToUuid == null) {
                        throw new NotFoundException("Player with username '%s' was not found".formatted(query));
                    }
                    uuid = UUIDUtils.parseUuid(mojangUsernameToUuid.uuid());
                }
                assert uuid != null;

                MojangProfileToken token = this.mojangService.getProfile(uuid.toString(), this.lookupRateLimiter);
                if (token == null) {
                    throw new NotFoundException("Player '%s' was not found".formatted(query));
                }
                return this.self.createPlayer(token);
            }

            PlayerRow playerRow = optionalPlayerRow.get();
            // Only refresh on-demand for viewed players; the background loop owns the long tail.
            HotState refreshState = this.refreshHotRepository.findViewedAndDue(playerRow.getPid(), Instant.now()).orElse(null);
            if (refreshState != null && this.refreshesInFlight.add(playerRow.getUuid())) {
                Main.EXECUTOR.execute(() -> {
                    try {
                        MojangProfileToken token = this.mojangService.getProfile(playerRow.getUuid().toString(), this.onDemandRefreshRateLimiter);
                        if (token == null) {
                            this.bumpRefreshFailure(playerRow.getPid());
                            return;
                        }
                        this.self.updatePlayer(playerRow, refreshState, token);
                    } catch (Exception exception) {
                        this.bumpRefreshFailure(playerRow.getPid());
                    } finally {
                        this.refreshesInFlight.remove(playerRow.getUuid());
                    }
                });
            }
            return playerRow;
        });
    }

    /**
     * Creates the player, or returns the existing one when another transaction created it first.
     */
    @Transactional
    public PlayerRow createPlayer(MojangProfileToken token) {
        UUID id = UUIDUtils.parseUuid(token.getId());
        Instant now = Instant.now();

        SkinRow skin = this.skinService.getOrCreateSkin(token.getSkinAndCape().left());
        CapeTextureToken capeToken = token.getSkinAndCape().right();
        CapeRow cape = capeToken != null ? this.capeService.getOrCreateCape(capeToken) : null;

        this.playerCreateRepository.insertAll(List.of(new PlayerRow(
                id,
                token.getName(),
                token.getLegacy() != null && token.getLegacy(),
                skin,
                cape,
                now
        )), now);
        return this.playerRepository.findByUuid(id).orElseThrow();
    }

    @Transactional
    public void createPlayers(List<MojangProfileToken> tokens) {
        Set<String> skinTextureIds = tokens.stream().map(token -> token.getSkinAndCape().left().getTextureId()).collect(Collectors.toSet());
        Set<String> capeTextureIds = tokens.stream()
                .map(token -> token.getSkinAndCape().right())
                .filter(Objects::nonNull)
                .map(CapeTextureToken::getTextureId)
                .collect(Collectors.toSet());

        Map<String, SkinRow> skinsByTextureId = new HashMap<>(this.skinService.findByTextureIds(skinTextureIds));
        Map<String, CapeRow> capesByTextureId = new HashMap<>(this.capeService.findByTextureIds(capeTextureIds));

        // Only textures the bulk lookup did not find need a create, which is the rare case.
        Map<String, CompletableFuture<SkinRow>> skinFutures = tokens.stream()
                .map(token -> token.getSkinAndCape().left())
                .filter(skinToken -> !skinsByTextureId.containsKey(skinToken.getTextureId()))
                .collect(Collectors.toMap(
                        SkinTextureToken::getTextureId,
                        skinToken -> CompletableFuture.supplyAsync(() ->
                                this.skinService.getOrCreateSkinCached(skinToken),
                                Main.EXECUTOR),
                        (first, second) -> first));

        Map<String, CompletableFuture<CapeRow>> capeFutures = tokens.stream()
                .map(token -> token.getSkinAndCape().right())
                .filter(capeToken -> capeToken != null && !capesByTextureId.containsKey(capeToken.getTextureId()))
                .collect(Collectors.toMap(
                        CapeTextureToken::getTextureId,
                        capeToken -> CompletableFuture.supplyAsync(() ->
                                this.capeService.getOrCreateCapeCached(capeToken),
                                Main.EXECUTOR),
                        (first, second) -> first));

        CompletableFuture.allOf(Stream.concat(skinFutures.values().stream(), capeFutures.values().stream())
                .toArray(CompletableFuture[]::new)).join();
        skinFutures.forEach((textureId, future) -> skinsByTextureId.put(textureId, future.join()));
        capeFutures.forEach((textureId, future) -> capesByTextureId.put(textureId, future.join()));

        List<UUID> ids = tokens.stream().map(token -> UUIDUtils.parseUuid(token.getId())).toList();
        Set<UUID> existingIds = this.playerRepository.findExistingUuids(ids);

        List<PlayerRow> playerRows = new ArrayList<>();

        Instant now = Instant.now();
        List<MojangProfileToken> byId = tokens.stream().sorted(Comparator.comparing(token -> UUIDUtils.parseUuid(token.getId()).toString())).toList();
        for (MojangProfileToken token : byId) {
            UUID id = UUIDUtils.parseUuid(token.getId());
            if (existingIds.contains(id)) {
                continue;
            }
            SkinRow skin = skinsByTextureId.get(token.getSkinAndCape().left().getTextureId());
            CapeTextureToken capeToken = token.getSkinAndCape().right();
            CapeRow cape = capeToken != null ? capesByTextureId.get(capeToken.getTextureId()) : null;

            playerRows.add(new PlayerRow(id, token.getName(), token.getLegacy() != null && token.getLegacy(),
                    skin, cape, now));
        }

        if (playerRows.isEmpty()) {
            return;
        }

        int inserted = this.playerCreateRepository.insertAll(playerRows, now);
        MetricService.getMetric(PlayersCreatedMetric.class).inc(inserted);
    }

    /**
     * Prepares and persists a single player refresh. Used by the background refresh pipeline.
     * <p>
     * A refresh that found nothing to change never touches the player row: its new schedule is
     * appended to {@code unchanged} for the caller to write in one batch via
     * {@link #persistUnchangedRefreshes}. A detected username change is pushed by the refreshing
     * thread as soon as it is committed, rather than collected and sent once a whole chunk finished.
     *
     * @return whether the refresh was persisted or queued for the batch write
     */
    public boolean persistPlayerRefresh(PlayerUpdate playerUpdate, Collection<ScheduleUpdate> unchanged) {
        DuePlayer duePlayer = playerUpdate.player();
        UUID playerId = duePlayer.uuid();
        try {
            PreparedPlayerUpdate prepared = preparePlayerUpdate(playerUpdate);
            if (!prepared.changesRow()) {
                Instant now = Instant.now();
                // A cold player that changed nothing has no schedule to write.
                if (duePlayer.hot()) {
                    unchanged.add(scheduleRefresh(duePlayer, duePlayer.skinId(), duePlayer.capeTextureId() != null, false, now));
                }
                this.refreshCheckLog.record(duePlayer, false, now);
                return true;
            }
            RecentUsernameChange usernameChange;
            this.persistSemaphore.acquire();
            try {
                usernameChange = this.self.persistPlayerUpdate(prepared);
            } finally {
                this.persistSemaphore.release();
            }
            broadcastUsernameChange(usernameChange);
            return true;
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            log.warn("Interrupted while refreshing player {}", playerId);
            this.bumpRefreshFailure(duePlayer.pid());
            return false;
        } catch (Exception exception) {
            log.warn("Failed to refresh player {}: {}", playerId, exception.toString());
            log.debug("Failed to refresh player {}", playerId, exception);
            this.bumpRefreshFailure(duePlayer.pid());
            return false;
        }
    }

    /**
     * Writes the schedules of refreshes that found no change, in one statement.
     */
    public void persistUnchangedRefreshes(Collection<ScheduleUpdate> schedules) {
        if (schedules.isEmpty()) {
            return;
        }
        this.refreshHotRepository.recordUnchanged(schedules, Instant.now());
        MetricService.getMetric(AccountsUpdatedMetric.class).inc(schedules.size());
    }

    public void updatePlayer(PlayerRow playerRow, HotState refreshState, MojangProfileToken token) {
        CapeRow cape = playerRow.getCape();
        DuePlayer player = new DuePlayer(
                playerRow.getPid(),
                playerRow.getUuid(),
                playerRow.getUsername(),
                playerRow.isLegacyAccount(),
                playerRow.getSkin().getId(),
                playerRow.getSkin().getTextureId(),
                cape != null ? cape.getTextureId() : null,
                true,
                refreshState.changeCount(),
                refreshState.observedDays(),
                refreshState.lastUpdated()
        );
        List<ScheduleUpdate> unchanged = new ArrayList<>(1);
        this.persistPlayerRefresh(new PlayerUpdate(player, token), unchanged);
        this.persistUnchangedRefreshes(unchanged);
    }

    private ScheduleUpdate scheduleRefresh(DuePlayer player, long skinId, boolean hasCape, boolean hadChanges, Instant now) {
        double priorMultiplier = this.refreshPrior.multiplier(skinId, hasCape);
        PlayerRefreshSchedule.Evidence evidence = PlayerRefreshSchedule.update(
                player.changeCount(), player.observedDays(), player.lastUpdated(), now, hadChanges, priorMultiplier);
        MetricService.getMetric(PlayerRefreshMetric.class).recordInterval(evidence.nextInterval());
        return new ScheduleUpdate(player.pid(), now.plus(evidence.nextInterval()),
                evidence.changeCount(), evidence.observedDays(), now);
    }

    /**
     * The most recent username changes, newest first.
     */
    public List<RecentUsernameChange> getRecentNameChanges() {
        return this.recentNameChangeRepository.getRecent();
    }

    /**
     * Records one committed username change for the prefill list and pushes it to every client on the
     * name-change WebSocket.
     *
     * @param usernameChange the change to push, or null when the refresh found no change
     */
    void broadcastUsernameChange(RecentUsernameChange usernameChange) {
        if (usernameChange == null) {
            return;
        }
        this.recentNameChangeRepository.push(usernameChange);
        WebSocketManager.getWebsocket(NameChangeWebSocket.class).sendMessageToAll(usernameChange);
    }

    /**
     * Resolves skin/cape rows without holding a player row lock.
     */
    private PreparedPlayerUpdate preparePlayerUpdate(PlayerUpdate playerUpdate) {
        DuePlayer snapshot = playerUpdate.player();
        MojangProfileToken token = playerUpdate.token();
        Tuple<SkinTextureToken, CapeTextureToken> skinAndCape = token.getSkinAndCape();
        SkinTextureToken skinToken = skinAndCape != null ? skinAndCape.left() : null;
        CapeTextureToken capeToken = skinAndCape != null ? skinAndCape.right() : null;

        SkinRow newSkin = null;
        if (skinToken != null && !snapshot.skinTextureId().equals(skinToken.getTextureId())) {
            newSkin = this.skinService.getOrCreateSkinCached(skinToken);
        }

        // A profile without a textures payload (null skinAndCape) means Mojang returned no skin/cape
        // data at all; keep the stored assets unchanged instead of treating them as removed.
        String newCapeTextureId = capeToken != null ? capeToken.getTextureId() : null;
        boolean capeChanged = skinAndCape != null && !Objects.equals(snapshot.capeTextureId(), newCapeTextureId);
        CapeRow newCape = null;
        if (capeChanged && capeToken != null) {
            newCape = this.capeService.getOrCreateCapeCached(capeToken);
        }

        boolean changesRow = newSkin != null || capeChanged
                || !snapshot.username().equals(token.getName())
                || snapshot.legacyAccount() != token.isLegacy();
        return new PreparedPlayerUpdate(snapshot, token, newSkin, newCape, capeChanged, changesRow);
    }

    /**
     * Applies the changes to the player row and appends one event per change, in one transaction.
     *
     * @return the username change, for the caller to broadcast once this transaction has committed, or null when the name is unchanged
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public RecentUsernameChange persistPlayerUpdate(PreparedPlayerUpdate prepared) {
        Instant now = Instant.now();
        Optional<PlayerRow> locked = this.playerRepository.findByUuidForUpdate(prepared.player().uuid());
        if (locked.isEmpty()) {
            return null;
        }

        PlayerRow playerRow = locked.get();
        MojangProfileToken token = prepared.token();
        long pid = playerRow.getPid();
        int changeCount = 0;
        List<OutboxEvent> events = new ArrayList<>(3);

        if (playerRow.isLegacyAccount() != token.isLegacy()) {
            playerRow.setLegacyAccount(token.isLegacy());
        }

        if (prepared.newSkin() != null && !playerRow.getSkin().getTextureId().equals(prepared.newSkin().getTextureId())) {
            events.add(new OutboxEvent(pid, new SkinPayload(prepared.newSkin().getId(), playerRow.getSkin().getId()), now));
            playerRow.setSkin(prepared.newSkin());
            changeCount++;
            MetricService.getMetric(PlayerChangesDetectedMetric.class).record(PlayerChangesDetectedMetric.SKIN);
        }

        if (prepared.capeChanged()) {
            CapeRow currentCape = playerRow.getCape();
            CapeRow targetCape = prepared.newCape();
            String currentCapeTextureId = currentCape != null ? currentCape.getTextureId() : null;
            String targetCapeTextureId = targetCape != null ? targetCape.getTextureId() : null;
            if (!Objects.equals(currentCapeTextureId, targetCapeTextureId)) {
                events.add(new OutboxEvent(pid, new CapePayload(
                        targetCape != null ? targetCape.getId() : null,
                        currentCape != null ? currentCape.getId() : null), now));
                playerRow.setCape(targetCape);
                changeCount++;
                MetricService.getMetric(PlayerChangesDetectedMetric.class).record(PlayerChangesDetectedMetric.CAPE);
            }
        }

        RecentUsernameChange usernameChange = null;
        String previousUsername = playerRow.getUsername();
        if (!previousUsername.equals(token.getName())) {
            playerRow.setUsername(token.getName());
            events.add(new OutboxEvent(pid, new NamePayload(token.getName(), false), now));
            usernameChange = new RecentUsernameChange(playerRow.getUuid(), token.getName(), previousUsername, now);
            changeCount++;
            MetricService.getMetric(PlayerChangesDetectedMetric.class).record(PlayerChangesDetectedMetric.USERNAME);
        }

        boolean hadChanges = changeCount > 0;
        ScheduleUpdate schedule = scheduleRefresh(prepared.player(), playerRow.getSkin().getId(), playerRow.getCape() != null, hadChanges, now);
        this.refreshCheckLog.record(prepared.player(), hadChanges, now);
        if (hadChanges) {
            this.refreshHotRepository.upsertSchedules(List.of(schedule));
        } else if (prepared.player().hot()) {
            this.refreshHotRepository.recordUnchanged(List.of(schedule), now);
        }
        this.eventOutboxRepository.append(events);
        if (usernameChange != null) {
            this.previousUsernameCheckRepository.upsert(previousUsername, now.plus(PREVIOUS_USERNAME_DELAY));
        }

        MetricService.getMetric(AccountsUpdatedMetric.class).inc(1);
        return usernameChange;
    }

    private record PreparedPlayerUpdate(
            DuePlayer player,
            MojangProfileToken token,
            SkinRow newSkin,
            CapeRow newCape,
            boolean capeChanged,
            boolean changesRow
    ) {}

    /**
     * Builds the basic form of every player with one bulk owner-count query per cosmetic family for the
     * whole list.
     */
    public List<BasicPlayer> toBasicPlayers(Collection<PlayerRow> players) {
        PlayerOwnerCounts ownerTotals = ownerTotals(
                players.stream().map((player) -> player.getSkin().getId()).toList(),
                players.stream().map(PlayerRow::getCape).filter(Objects::nonNull).map(CapeRow::getId).toList());
        return players.stream().map((player) -> BasicPlayer.fromRow(player, ownerTotals)).toList();
    }

    /**
     * Builds the full form of every player. The histories of the whole list are read in one query per
     * kind, then the owner counts of every skin and cape on the response are fetched together.
     */
    public List<FullPlayer> toFullPlayers(Collection<PlayerRow> players) {
        List<Long> pids = players.stream().map(PlayerRow::getPid).toList();
        Map<Long, List<Change<Long>>> skinChanges = this.playerHistoryRepository.skinHistories(pids);
        Map<Long, List<Change<Long>>> capeChanges = this.playerHistoryRepository.capeHistories(pids);
        Map<Long, List<Change<String>>> nameChanges = this.playerHistoryRepository.nameHistories(pids);

        Set<Long> skinIds = new HashSet<>();
        Set<Long> capeIds = new HashSet<>();
        for (PlayerRow player : players) {
            skinIds.add(player.getSkin().getId());
            skinIds.addAll(cosmeticIds(skinChanges.getOrDefault(player.getPid(), List.of())));
            if (player.getCape() != null) {
                capeIds.add(player.getCape().getId());
            }
            capeIds.addAll(cosmeticIds(capeChanges.getOrDefault(player.getPid(), List.of())));
        }
        PlayerOwnerCounts ownerTotals = ownerTotals(skinIds, capeIds);
        Map<Long, PlayerRefreshRepository.PlayerStats> statsByPid = this.playerRefreshRepository.loadStats(pids);
        Map<Long, Long> submittedUuidsByPid = this.playerSubmissionRepository.countFor(pids);
        Map<Long, SkinRow> skinRows = this.skinService.getSkinRows(skinIds);
        Map<Long, CapeRow> capeRows = this.capeService.getCapeRows(capeIds);

        List<FullPlayer> fullPlayers = new ArrayList<>(players.size());
        for (PlayerRow player : players) {
            CapeRow cape = player.getCape();
            PlayerRefreshRepository.PlayerStats stats = statsByPid.get(player.getPid());
            if (stats == null) {
                throw new IllegalStateException("Player %d does not exist".formatted(player.getPid()));
            }
            fullPlayers.add(FullPlayer.builder()
                    .uniqueId(player.getUuid())
                    .username(player.getUsername())
                    .skin(Skin.fromRowForPlayer(player.getSkin(), player.getUuid(), ownerTotals.skin(player.getSkin().getId())))
                    .cape(cape != null ? VanillaCape.fromRowForPlayer(cape, player.getUuid(), ownerTotals.cape(cape.getId())) : null)
                    .firstSeen(player.getFirstSeen())
                    .legacyAccount(player.isLegacyAccount())
                    .submittedUuids(submittedUuidsByPid.getOrDefault(player.getPid(), 0L))
                    .monthlyViews(stats.monthlyViews())
                    .skinHistory(skinHistory(skinChanges.getOrDefault(player.getPid(), List.of()), skinRows, ownerTotals))
                    .capeHistory(capeHistory(capeChanges.getOrDefault(player.getPid(), List.of()), capeRows, ownerTotals))
                    .usernameHistory(usernameHistory(nameChanges.getOrDefault(player.getPid(), List.of())))
                    .lastUpdated(stats.lastUpdated())
                    .build());
        }
        return fullPlayers;
    }

    private PlayerOwnerCounts ownerTotals(Collection<Long> skinIds, Collection<Long> capeIds) {
        return new PlayerOwnerCounts(
                this.ownerRepository.uniqueOwners(CosmeticFamily.SKIN, Set.copyOf(skinIds)),
                this.ownerRepository.uniqueOwners(CosmeticFamily.CAPE, Set.copyOf(capeIds)));
    }

    private static Set<Long> cosmeticIds(List<Change<Long>> changes) {
        return changes.stream().map(Change::value).filter(Objects::nonNull).collect(Collectors.toSet());
    }

    /**
     * Newest first, each name with the one it replaced. The first name has no previous.
     */
    private static Set<UsernameHistory> usernameHistory(List<Change<String>> changes) {
        return changes.stream()
                .map((change) -> new UsernameHistory(change.value(), change.previous(), change.at()))
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    /**
     * Oldest first. A skin worn again later keeps the time it was first seen on the player.
     */
    private static Set<Skin> skinHistory(List<Change<Long>> changes, Map<Long, SkinRow> skinRows, PlayerOwnerCounts ownerTotals) {
        Set<Skin> history = new LinkedHashSet<>();
        for (Map.Entry<Long, Instant> firstSeen : firstSeenByCosmetic(changes).entrySet()) {
            SkinRow row = skinRows.get(firstSeen.getKey());
            if (row != null) {
                Skin skin = Skin.fromRow(row, ownerTotals.skin(row.getId()));
                skin.setFirstSeen(firstSeen.getValue());
                history.add(skin);
            }
        }
        return history;
    }

    private static Set<VanillaCape> capeHistory(List<Change<Long>> changes, Map<Long, CapeRow> capeRows, PlayerOwnerCounts ownerTotals) {
        Set<VanillaCape> history = new LinkedHashSet<>();
        for (Map.Entry<Long, Instant> firstSeen : firstSeenByCosmetic(changes).entrySet()) {
            CapeRow row = capeRows.get(firstSeen.getKey());
            if (row != null) {
                VanillaCape cape = VanillaCape.fromRow(row, ownerTotals.cape(row.getId()));
                cape.setFirstSeen(firstSeen.getValue());
                history.add(cape);
            }
        }
        return history;
    }

    /**
     * Walks a newest-first history from its end, so each cosmetic maps to the instant it first appeared.
     * A removed cape (null value) is skipped.
     */
    private static Map<Long, Instant> firstSeenByCosmetic(List<Change<Long>> newestFirst) {
        Map<Long, Instant> firstSeen = new LinkedHashMap<>();
        for (Change<Long> change : newestFirst.reversed()) {
            if (change.value() != null) {
                firstSeen.putIfAbsent(change.value(), change.at());
            }
        }
        return firstSeen;
    }

    public List<PlayerRow> searchPlayers(String query) {
        return this.playerRepository.searchByUsernamePrefix(query, MAX_PLAYER_SEARCH_RESULTS);
    }

    /**
     * Gets one page of a leaderboard. Only the first {@value MAX_PAGES} pages exist, so
     * the reported totals are capped there.
     *
     * @throws BadRequestException when the page is outside the list
     */
    public Pagination.Page<PlayerListEntry> getPlayerList(Leaderboard<Long> leaderboard, int page) {
        if (page > MAX_PAGES) {
            throw new BadRequestException("Invalid or unknown page '%s'".formatted(page));
        }
        long totalItems = leaderboard.count(PLAYERS_PER_PAGE * MAX_PAGES);
        Pagination<PlayerListEntry> pagination = new Pagination<PlayerListEntry>()
                .setItemsPerPage(PLAYERS_PER_PAGE)
                .setTotalItems(totalItems);
        return pagination.getPage(page, (callback) -> {
            List<Leaderboard.Ranked<Long>> ranked = leaderboard.page(callback.limit(), callback.skip());
            Map<Long, PlayerRow> playersByPid = this.playerRepository.findAllById(ranked.stream().map(Leaderboard.Ranked::id).toList()).stream()
                    .collect(Collectors.toMap(PlayerRow::getPid, Function.identity()));
            List<Integer> positions = new ArrayList<>(ranked.size());
            List<PlayerRow> pagePlayers = new ArrayList<>(ranked.size());
            for (int i = 0; i < ranked.size(); i++) {
                PlayerRow player = playersByPid.get(ranked.get(i).id());
                if (player != null) {
                    positions.add(i);
                    pagePlayers.add(player);
                }
            }
            List<BasicPlayer> basicPlayers = toBasicPlayers(pagePlayers);
            List<PlayerListEntry> entries = new ArrayList<>(pagePlayers.size());
            for (int i = 0; i < pagePlayers.size(); i++) {
                int position = positions.get(i);
                entries.add(new PlayerListEntry(callback.skip() + position + 1, basicPlayers.get(i), ranked.get(position).value()));
            }
            return entries;
        });
    }

    /**
     * A player's name and how many UUIDs have been submitted for them.
     */
    public record SubmittedPlayer(String username, long submittedUuids) {}

    /**
     * Gets the players with the most submitted UUIDs, highest first.
     *
     * <p>Leaderboard entries whose player no longer exists are dropped.
     */
    public List<SubmittedPlayer> getTopSubmittedPlayers(int amount) {
        List<Leaderboard.Ranked<Long>> ranked = this.submittedUuidsLeaderboard.page(amount, 0);
        Map<Long, PlayerIdentity> identities = this.playerIdRepository.findByPids(ranked.stream().map(Leaderboard.Ranked::id).toList());
        return ranked.stream()
                .filter(entry -> identities.containsKey(entry.id()))
                .map(entry -> new SubmittedPlayer(identities.get(entry.id()).username(), entry.value()))
                .toList();
    }

    public Set<UUID> getExistingPlayerIds(List<UUID> ids) {
        return this.playerRepository.findExistingUuids(ids);
    }

    /**
     * Adds each submitter's count to their total. Submitters who are not tracked players are skipped.
     */
    public void incrementSubmittedUuids(Map<UUID, Long> countsBySubmitter) {
        Map<UUID, Long> pids = this.playerIdRepository.findPidsByUuids(countsBySubmitter.keySet());
        Map<Long, Long> countsByPid = new HashMap<>();
        countsBySubmitter.forEach((submitter, count) -> {
            Long pid = pids.get(submitter);
            if (pid != null) {
                countsByPid.put(pid, count);
            }
        });
        this.playerSubmissionRepository.incrementAll(countsByPid);
    }

    public void bumpRefreshFailure(long pid) {
        this.refreshHotRepository.bumpFailures(
                List.of(pid),
                Instant.now().plus(PlayerRefreshSchedule.FAILURE_BACKOFF)
        );
    }

    public void bumpRefreshFailures(Collection<Long> pids) {
        if (pids.isEmpty()) {
            return;
        }
        this.refreshHotRepository.bumpFailures(
                pids,
                Instant.now().plus(PlayerRefreshSchedule.FAILURE_BACKOFF)
        );
    }

    public record PlayerUpdate(DuePlayer player, MojangProfileToken token) {}
}
