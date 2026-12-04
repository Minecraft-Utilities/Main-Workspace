package xyz.mcutils.backend.service;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.context.annotation.Lazy;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import xyz.mcutils.backend.config.CacheProperties;
import xyz.mcutils.backend.Constants;
import xyz.mcutils.backend.Main;
import xyz.mcutils.backend.common.*;
import xyz.mcutils.backend.common.renderer.RenderOptions;
import xyz.mcutils.backend.config.AppConfig;
import xyz.mcutils.backend.exception.impl.BadRequestException;
import xyz.mcutils.backend.exception.impl.NotFoundException;
import xyz.mcutils.backend.leaderboard.Leaderboard;
import xyz.mcutils.backend.leaderboard.impl.cape.top.TopCapesLeaderboard;
import xyz.mcutils.backend.metric.impl.cape.CapeRenderMetric;
import xyz.mcutils.backend.model.domain.cape.Cape;
import xyz.mcutils.backend.model.domain.cape.impl.VanillaCape;
import xyz.mcutils.backend.model.domain.player.PlayerOwnerCounts;
import xyz.mcutils.backend.model.persistence.postgres.CapeRow;
import xyz.mcutils.backend.model.token.mojang.CapeTextureToken;
import xyz.mcutils.backend.common.OwnerPages;
import xyz.mcutils.backend.model.domain.cape.CapeOwnerEntry;
import xyz.mcutils.backend.repository.clickhouse.CosmeticFamily;
import xyz.mcutils.backend.repository.clickhouse.OwnerRepository;
import xyz.mcutils.backend.repository.postgres.CapeRepository;
import xyz.mcutils.backend.repository.postgres.PlayerIdRepository;
import xyz.mcutils.backend.repository.postgres.PlayerRepository;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

@Service
@Slf4j
public class CapeService {
    public static CapeService INSTANCE;

    private final StorageService storageService;
    private final PlayerService playerService;
    private final CapeRepository capeRepository;
    private final PlayerRepository playerRepository;
    private final OwnerRepository ownerRepository;
    private final PlayerIdRepository playerIdRepository;
    private final OwnerPages ownerPages;
    private final TopCapesLeaderboard topCapesLeaderboard;
    private final WebRequest webRequest;
    private final AdaptiveRateLimiter textureRateLimiter;
    private final CoalescingLoader<String, byte[]> textureLoader = new CoalescingLoader<>(Main.EXECUTOR);
    private final CoalescingLoader<String, CapeRow> capeCreationLoader = new CoalescingLoader<>(Runnable::run);
    private final Cache<String, byte[]> renderedCapeCache;
    private final TransactionTemplate transactionTemplate;
    private final boolean cacheEnabled;

    @Value("${mc-utils.renderer.cape.enabled}")
    private boolean renderingEnabled;

    @Value("${mc-utils.renderer.cape.limits.min_size}")
    private int minPartSize;

    @Value("${mc-utils.renderer.cape.limits.max_size}")
    private int maxPartSize;

    @Value("${mc-utils.webhooks.new_cape_discovered}")
    private String newCapeDiscoveredWebhook;

    public CapeService(StorageService storageService, @Lazy PlayerService playerService,
                       CapeRepository capeRepository, PlayerRepository playerRepository,
                       OwnerRepository ownerRepository, PlayerIdRepository playerIdRepository, OwnerPages ownerPages,
                       TopCapesLeaderboard topCapesLeaderboard, WebRequest webRequest,
                       PlatformTransactionManager transactionManager, CacheProperties cacheProperties,
                       @Value("${mc-utils.renderer.cape.cache}") boolean renderCacheFlag,
                       @Value("${mc-utils.request-limits.cape-texture:200}") double textureRequestsPerSecond) {
        this.textureRateLimiter = new AdaptiveRateLimiter("cape-texture", textureRequestsPerSecond);
        this.cacheEnabled = cacheProperties.allows(renderCacheFlag);
        long renderedCapeLimit = cacheProperties.limit(128L * 1024 * 1024);
        // Caffeine treats a zero maximum weight as unbounded, so the off state needs a zero maximum size.
        this.renderedCapeCache = renderedCapeLimit == 0
                ? Caffeine.<String, byte[]>newBuilder().maximumSize(0).build()
                : Caffeine.newBuilder()
                        .expireAfterAccess(6, TimeUnit.HOURS)
                        .maximumWeight(renderedCapeLimit)
                        .weigher((String key, byte[] value) -> value.length)
                        .build();
        this.storageService = storageService;
        this.playerService = playerService;
        this.capeRepository = capeRepository;
        this.playerRepository = playerRepository;
        this.ownerRepository = ownerRepository;
        this.playerIdRepository = playerIdRepository;
        this.ownerPages = ownerPages;
        this.topCapesLeaderboard = topCapesLeaderboard;
        this.webRequest = webRequest;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    @PostConstruct
    public void init() {
        INSTANCE = this;
    }

    public VanillaCape getCape(String query) {
        CapeRow capeRow = this.getCapeByQuery(query);
        OwnerRepository.Counts counts = this.ownerRepository.counts(CosmeticFamily.CAPE, capeRow.getId());
        VanillaCape cape = VanillaCape.fromRow(capeRow, counts.uniqueOwners());

        this.ownerRepository.firstOwner(CosmeticFamily.CAPE, capeRow.getId())
                .map((firstOwner) -> this.playerIdRepository.findByPids(List.of(firstOwner.pid())).get(firstOwner.pid()))
                .ifPresent((player) -> cape.setFirstSeenUsing(player.username()));

        List<String> usersOwning = this.playerRepository.findUsernamesByCapeId(capeRow.getId(), PageRequest.of(0, 250));
        cape.setAccountsSeenOwning(usersOwning);
        cape.setCurrentOwners(counts.currentOwners());

        return cape;
    }

    /**
     * Gets one page of the players that own a cape.
     *
     * @param query the cape to list owners of, in any form {@link #getCapeByQuery} accepts
     * @param page  the page to get, starting at 1
     * @param sort  {@code newest} or {@code oldest}
     * @return the page of owners
     */
    public Pagination.Page<CapeOwnerEntry> getPaginatedOwners(String query, int page, String sort) {
        CapeRow cape = this.getCapeByQuery(query);
        return this.ownerPages.page(CosmeticFamily.CAPE, cape.getId(), page, sort, CapeOwnerEntry::new);
    }

    /**
     * Loads cape rows by id. Ids that do not exist are absent from the result.
     */
    public Map<Long, CapeRow> getCapeRows(Collection<Long> ids) {
        return this.capeRepository.findAllById(ids).stream()
                .collect(Collectors.toMap(CapeRow::getId, Function.identity()));
    }

    /**
     * Gets a cape that is only rendered or fetched as a texture, in any form {@link #getCapeByQuery} accepts.
     *
     * @throws NotFoundException when no cape matches the query
     */
    public VanillaCape getCapeForRender(String query) {
        return VanillaCape.fromRowForRender(this.getCapeByQuery(query));
    }

    /**
     * Finds a cape row from the cape id, the texture id, or the username or UUID of a player wearing it.
     * An all-digit query is tried as a cape id first and as a username second, because digits-only names
     * are valid usernames.
     *
     * @throws NotFoundException when no cape matches, or the named player has no cape
     */
    private CapeRow getCapeByQuery(String query) {
        if (!query.isEmpty() && query.chars().allMatch(Character::isDigit)) {
            // All-digit names are valid usernames, so an ID miss falls through to a player lookup.
            Optional<CapeRow> byCapeId = query.length() <= 18 ? this.capeRepository.findById(Long.parseLong(query)) : Optional.empty();
            if (byCapeId.isPresent()) {
                return byCapeId.get();
            }
            if (!UUIDUtils.isUuid(query)) {
                Optional<CapeRow> byPlayer = this.playerRepository.findCapeByUsernameIgnoreCase(query);
                if (byPlayer.isPresent()) {
                    return byPlayer.get();
                }
            }
            throw new NotFoundException("Cape not found");
        }
        // By player (name or UUID)
        if (query.length() <= 36) {
            CapeRow cape = this.playerService.getPlayer(query).getCape();
            if (cape == null) {
                throw new NotFoundException("Player has no cape");
            }
            return cape;
        }
        // By texture ID
        Optional<CapeRow> optionalCapeRow = this.capeRepository.findByTextureId(query);
        if (optionalCapeRow.isEmpty()) {
            throw new NotFoundException("Cape not found");
        }
        return optionalCapeRow.get();
    }

    /**
     * Cached variant of {@link #getOrCreateCape(CapeTextureToken)}.
     */
    @Cacheable(value = "capeByTextureId", key = "#token.textureId")
    public CapeRow getOrCreateCapeCached(CapeTextureToken token) {
        return getOrCreateCape(token);
    }

    public Map<String, CapeRow> findByTextureIds(Collection<String> textureIds) {
        return this.capeRepository.findByTextureIdIn(textureIds).stream()
                .collect(Collectors.toMap(CapeRow::getTextureId, Function.identity()));
    }

    public CapeRow getOrCreateCape(CapeTextureToken token) {
        String textureId = token.getTextureId();
        return this.capeCreationLoader.get(textureId, () -> this.transactionTemplate.execute(_ -> {
            Optional<CapeRow> existing = this.capeRepository.findByTextureId(textureId);
            if (existing.isPresent()) {
                return existing.get();
            }
            CapeRow row = new CapeRow(null, textureId, Instant.now());
            CapeRow saved = this.capeRepository.save(row);
            notifyNewCapeDiscovered(token, saved);
            return saved;
        }));
    }

    private void notifyNewCapeDiscovered(CapeTextureToken token, CapeRow newCape) {
        try {
            DiscordWebhook discordWebhook = new DiscordWebhook(newCapeDiscoveredWebhook);
            discordWebhook.setUsername("New Cape Discovered");
            discordWebhook.addEmbed(new DiscordWebhook.EmbedObject()
                    .addField("Texture ID", token.getTextureId(), true)
                    .addField("Cape ID", String.valueOf(newCape.getId()), true)
            );
            discordWebhook.setContent("A new cape has been discovered! Check it out: %s/capes/%d".formatted(AppConfig.INSTANCE.getWebPublicUrl(), newCape.getId()));
            discordWebhook.execute();
        } catch (IOException exception) {
            log.warn(exception.getMessage());
        }
    }

    /**
     * Gets every cape ranked by unique owners.
     *
     * <p>The leaderboard yields ids in rank order and {@code findAllById} drops that order, so the
     * hydrated rows are put back in the leaderboard's order.
     */
    public List<VanillaCape> getCapes() {
        List<Long> capeIds = this.topCapesLeaderboard.page(Integer.MAX_VALUE, 0).stream()
                .map(Leaderboard.Ranked::id)
                .toList();
        Map<Long, CapeRow> capesById = this.getCapeRows(capeIds);
        PlayerOwnerCounts ownerCounts = new PlayerOwnerCounts(Map.of(), this.ownerRepository.uniqueOwners(CosmeticFamily.CAPE, capeIds));
        return capeIds.stream()
                .map(capesById::get)
                .filter(Objects::nonNull)
                .map((capeRow) -> VanillaCape.fromRow(capeRow, ownerCounts.cape(capeRow.getId())))
                .toList();
    }

    /**
     * Gets the cape image for the given cape.
     *
     * @param cape the cape to get the image for
     * @return the cape image
     */
    public byte[] getCapeTexture(Cape<?> cape) {
        return this.textureLoader.get(cape.getTextureId(), () -> {
            long start = System.currentTimeMillis();
            String fileName = "%s.png".formatted(cape.getTextureId());
            byte[] stored = this.storageService.get(StorageService.Bucket.VANILLA_CAPES, fileName);
            if (stored != null) {
                return stored;
            }
            log.debug("Downloading cape image for cape {}", cape.getTextureId());
            byte[] bytes = webRequest.request(cape.getRawTextureUrl(), this.textureRateLimiter).asBytes();
            if (bytes == null) {
                throw new IllegalStateException("Cape image for cape '%s' was not found".formatted(cape.getTextureId()));
            }
            log.debug("Downloaded cape image for cape {} in {}ms", cape.getTextureId(), System.currentTimeMillis() - start);
            this.storageService.upload(StorageService.Bucket.VANILLA_CAPES, fileName, MediaType.IMAGE_PNG_VALUE, bytes);
            return bytes;
        });
    }

    /**
     * Validates the deterministic inputs of a cape render, before any work is done. Callers that honour
     * conditional requests must run this first, or an error response can carry the image's ETag and be
     * answered with a 304 on retry.
     *
     * @param cape     the cape to render
     * @param typeName the cape part type (e.g. FRONT)
     * @param size     the output size (height; width derived from cape aspect)
     * @return the parsed part
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public Enum<?> validateRenderRequest(Cape<?> cape, String typeName, int size) {
        if (!renderingEnabled) {
            throw new BadRequestException("Cape rendering is currently disabled");
        }
        if (size < minPartSize || size > maxPartSize) {
            throw new BadRequestException("Invalid cape part size. Must be between " + minPartSize + " and " + maxPartSize);
        }

        Enum<?> part = cape.fromPartName(typeName);
        if (part == null || !((Cape) cape).supportsPart(part)) {
            throw new BadRequestException("Invalid or unsupported cape part: '%s'".formatted(typeName));
        }
        return part;
    }

    /**
     * Renders a cape part at the given size.
     *
     * @param cape     the cape to render
     * @param typeName the cape part type (e.g. FRONT)
     * @param size     the output size (height; width derived from cape aspect)
     * @return the cached cape part (PNG bytes)
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public byte[] renderCape(Cape<?> cape, String typeName, int size) {
        Enum<?> part = validateRenderRequest(cape, typeName, size);

        String sizeKey = "%s-%s-%s-%s-%d".formatted(Constants.RENDERER_VERSION, cape.getClass().getName(), cape.getTextureId(), part.name(), size);
        byte[] cached = cacheEnabled ? this.renderedCapeCache.getIfPresent(sizeKey) : null;
        if (cached != null) {
            MetricService.getMetric(CapeRenderMetric.class).recordHit();
            return cached;
        }

        // Warm the texture cache first so the render metric doesn't include storage reads or Mojang downloads.
        this.getCapeTexture(cape);

        long renderStart = System.currentTimeMillis();
        byte[] bytes = ImageUtils.imageToBytes(((Cape) cape).render(part, size, RenderOptions.DEFAULT), 1);
        if (cacheEnabled) {
            this.renderedCapeCache.put(sizeKey, bytes);
        }
        MetricService.getMetric(CapeRenderMetric.class).recordMiss(System.currentTimeMillis() - renderStart);
        return bytes;
    }
}
