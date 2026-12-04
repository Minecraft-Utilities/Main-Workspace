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
import xyz.mcutils.backend.exception.impl.BadRequestException;
import xyz.mcutils.backend.exception.impl.NotFoundException;
import xyz.mcutils.backend.leaderboard.Leaderboard;
import xyz.mcutils.backend.metric.impl.skin.SkinRenderMetric;
import xyz.mcutils.backend.model.domain.player.PlayerOwnerCounts;
import xyz.mcutils.backend.model.domain.skin.Skin;
import xyz.mcutils.backend.model.domain.skin.SkinOwnerEntry;
import xyz.mcutils.backend.model.persistence.postgres.PlayerRow;
import xyz.mcutils.backend.model.persistence.postgres.SkinRow;
import xyz.mcutils.backend.model.token.mojang.SkinTextureToken;
import xyz.mcutils.backend.repository.clickhouse.CosmeticFamily;
import xyz.mcutils.backend.repository.clickhouse.OwnerRepository;
import xyz.mcutils.backend.repository.postgres.PlayerRepository;
import xyz.mcutils.backend.repository.postgres.PlayerIdRepository;
import xyz.mcutils.backend.repository.postgres.SkinRepository;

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
public class SkinService {
    public static final String DEFAULT_SKIN = "31f477eb1a7beee631c2ca64d06f8f68fa93a3386d04452ab27f43acdf1b60cb"; // Steve
    public static final int SKINS_PER_PAGE = 20;
    public static SkinService INSTANCE;

    private final SkinRepository skinRepository;
    private final OwnerRepository ownerRepository;
    private final PlayerRepository playerRepository;
    private final PlayerIdRepository playerIdRepository;
    private final OwnerPages ownerPages;
    private final StorageService storageService;
    private final WebRequest webRequest;
    private final AdaptiveRateLimiter textureRateLimiter;
    /**
     * Rendered part cache. Weight-bounded (256MB) instead of entry-count-bounded so a few
     * 768px PNGs cannot pin the whole heap; per-size variants are cached under {@code key-size}.
     */
    private final Cache<String, byte[]> renderedSkinCache;
    /**
     * Upgraded/fixed texture bytes are content-addressed per textureId and never change.
     */
    private final Cache<String, byte[]> processedTextureCache;
    private final CoalescingLoader<String, byte[]> processedLoader = new CoalescingLoader<>(Main.EXECUTOR);
    private final CoalescingLoader<String, byte[]> textureLoader = new CoalescingLoader<>(Main.EXECUTOR);
    private final CoalescingLoader<String, SkinRow> skinCreationLoader = new CoalescingLoader<>(Runnable::run);
    private final TransactionTemplate transactionTemplate;
    private final LegacySkinCheckService legacySkinCheckService;

    private final boolean cacheEnabled;

    @Value("${mc-utils.renderer.skin.enabled}")
    private boolean renderingEnabled;

    @Value("${mc-utils.renderer.skin.limits.min_size}")
    private int minPartSize;

    @Value("${mc-utils.renderer.skin.limits.max_size}")
    private int maxPartSize;

    public SkinService(SkinRepository skinRepository, OwnerRepository ownerRepository, PlayerRepository playerRepository, PlayerIdRepository playerIdRepository,
                       OwnerPages ownerPages, StorageService storageService, WebRequest webRequest,
                       PlatformTransactionManager transactionManager,
                       @Lazy LegacySkinCheckService legacySkinCheckService, CacheProperties cacheProperties,
                       @Value("${mc-utils.renderer.skin.cache}") boolean renderCacheFlag,
                       @Value("${mc-utils.request-limits.skin-texture:200}") double textureRequestsPerSecond) {
        this.textureRateLimiter = new AdaptiveRateLimiter("skin-texture", textureRequestsPerSecond);
        this.cacheEnabled = cacheProperties.allows(renderCacheFlag);
        this.renderedSkinCache = buildCache(cacheProperties.limit(256L * 1024 * 1024), 6, TimeUnit.HOURS);
        this.processedTextureCache = buildCache(cacheProperties.limit(64L * 1024 * 1024), 24, TimeUnit.HOURS);
        this.skinRepository = skinRepository;
        this.ownerRepository = ownerRepository;
        this.playerRepository = playerRepository;
        this.playerIdRepository = playerIdRepository;
        this.ownerPages = ownerPages;
        this.storageService = storageService;
        this.webRequest = webRequest;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.legacySkinCheckService = legacySkinCheckService;
    }

    /**
     * Builds a weight-bounded cache, or an empty one when the master switch is off. Caffeine treats a
     * zero maximum weight as unbounded, so the disabled state needs a zero maximum size instead.
     */
    private static Cache<String, byte[]> buildCache(long maxWeight, long expireAfterAccess, TimeUnit unit) {
        if (maxWeight == 0) {
            return Caffeine.<String, byte[]>newBuilder().maximumSize(0).build();
        }
        return Caffeine.newBuilder()
                .expireAfterAccess(expireAfterAccess, unit)
                .maximumWeight(maxWeight)
                .weigher((String key, byte[] value) -> value.length)
                .build();
    }

    @PostConstruct
    public void init() {
        INSTANCE = this;
    }

    public Skin getSkin(String query) {
        SkinRow skinRow = this.getSkinByQuery(query);
        OwnerRepository.Counts counts = this.ownerRepository.counts(CosmeticFamily.SKIN, skinRow.getId());
        Skin skin = Skin.fromRow(skinRow, counts.uniqueOwners());

        this.ownerRepository.firstOwner(CosmeticFamily.SKIN, skinRow.getId())
                .map((firstOwner) -> this.playerIdRepository.findByPids(List.of(firstOwner.pid())).get(firstOwner.pid()))
                .ifPresent((player) -> skin.setFirstSeenUsing(player.username()));

        List<String> usersUsing = this.playerRepository.findUsernamesBySkinId(skinRow.getId(), PageRequest.of(0, 250));
        skin.setAccountsSeenUsing(usersUsing);
        skin.setCurrentOwners(counts.currentOwners());

        return skin;
    }

    /**
     * Gets one page of the players that have used a skin.
     *
     * @param query the skin to list owners of, in any form {@link #getSkinByQuery} accepts
     * @param page  the page to get, starting at 1
     * @param sort  {@code newest} or {@code oldest}
     * @return the page of owners
     */
    public Pagination.Page<SkinOwnerEntry> getPaginatedOwners(String query, int page, String sort) {
        SkinRow skin = this.getSkinByQuery(query);
        return this.ownerPages.page(CosmeticFamily.SKIN, skin.getId(), page, sort, SkinOwnerEntry::new);
    }

    /**
     * Loads skin rows by id. Ids that do not exist are absent from the result.
     */
    public Map<Long, SkinRow> getSkinRows(Collection<Long> ids) {
        return this.skinRepository.findAllById(ids).stream()
                .collect(Collectors.toMap(SkinRow::getId, Function.identity()));
    }

    /**
     * Gets a skin that is only rendered or fetched as a texture, in any form {@link #getSkinByQuery} accepts.
     *
     * @throws NotFoundException when no skin matches the query
     */
    public Skin getSkinForRender(String query) {
        return Skin.fromRowForRender(this.getSkinByQuery(query));
    }

    /**
     * Finds a skin row from the skin id, the texture id, or the username or UUID of a player wearing it.
     * An all-digit query is tried as a skin id first and as a username second, because digits-only names
     * are valid usernames.
     *
     * @throws NotFoundException when no skin matches the query
     */
    private SkinRow getSkinByQuery(String query) {
        if (!query.isEmpty() && query.chars().allMatch(Character::isDigit)) {
            // All-digit names are valid usernames, so an ID miss falls through to a player lookup.
            Optional<SkinRow> bySkinId = query.length() <= 18 ? this.skinRepository.findById(Long.parseLong(query)) : Optional.empty();
            if (bySkinId.isPresent()) {
                return bySkinId.get();
            }
            if (!UUIDUtils.isUuid(query)) {
                Optional<SkinRow> byPlayer = this.playerRepository.findSkinByUsernameIgnoreCase(query);
                if (byPlayer.isPresent()) {
                    return byPlayer.get();
                }
            }
            throw new NotFoundException("Skin not found");
        }
        // By player (name or UUID)
        if (query.length() <= 36) {
            return this.getPlayerSkinRow(query);
        }
        // By texture ID
        Optional<SkinRow> optionalSkinRow = this.skinRepository.findByTextureId(query);
        if (optionalSkinRow.isEmpty()) {
            throw new NotFoundException("Skin not found");
        }
        return optionalSkinRow.get();
    }

    private SkinRow getPlayerSkinRow(String playerQuery) {
        boolean isUsername = !UUIDUtils.isUuid(playerQuery);
        Optional<SkinRow> optionalSkinRow = isUsername
                ? this.playerRepository.findSkinByUsernameIgnoreCase(playerQuery)
                : this.playerRepository.findSkinByUuid(UUIDUtils.parseUuid(playerQuery));
        if (optionalSkinRow.isEmpty()) {
            throw new NotFoundException("Skin not found for player '%s'".formatted(playerQuery));
        }
        return optionalSkinRow.get();
    }

    /**
     * When {@code query} is a player username or UUID, returns that player's current username
     * for Content-Disposition filenames on rendered skin parts.
     */
    public Optional<String> findPlayerUsernameForSkinQuery(String query) {
        if (query.isEmpty() || query.length() > 36) {
            return Optional.empty();
        }
        boolean isUsername = !UUIDUtils.isUuid(query);
        Optional<PlayerRow> player = isUsername
                ? this.playerRepository.findByUsernameIgnoreCase(query)
                : this.playerRepository.findByUuid(UUIDUtils.parseUuid(query));
        return player.map(PlayerRow::getUsername);
    }

    /**
     * Cached variant of {@link #getOrCreateSkin(SkinTextureToken)}.
     */
    @Cacheable(value = "skinByTextureId", key = "#token.textureId")
    public SkinRow getOrCreateSkinCached(SkinTextureToken token) {
        return getOrCreateSkin(token);
    }

    public Map<String, SkinRow> findByTextureIds(Collection<String> textureIds) {
        return this.skinRepository.findByTextureIdIn(textureIds).stream()
                .collect(Collectors.toMap(SkinRow::getTextureId, Function.identity()));
    }

    public SkinRow getOrCreateSkin(SkinTextureToken token) {
        String textureId = token.getTextureId();
        return this.skinCreationLoader.get(textureId, () -> this.transactionTemplate.execute(_ -> {
            Optional<SkinRow> existing = this.skinRepository.findByTextureId(textureId);
            if (existing.isPresent()) {
                return existing.get();
            }
            Skin.Model model = token.metadata() == null
                    ? Skin.Model.DEFAULT
                    : Skin.Model.valueOf(token.metadata().model().toUpperCase());
            SkinRow row = new SkinRow(textureId, model, false, Instant.now());
            SkinRow saved = this.skinRepository.save(row);
            this.legacySkinCheckService.enqueue(textureId);
            return saved;
        }));
    }

    /**
     * Gets one page of skins ranked by the given leaderboard.
     *
     * <p>The leaderboard yields the ranked ids, which are hydrated in rank order because
     * {@code findAllById} returns rows in no particular order.
     *
     * @param page       the page to get, starting at 1
     * @param leaderboard the ranking whose ids make up the page
     * @return the page of hydrated skins
     */
    public Pagination.Page<Skin> getPaginatedSkins(int page, Leaderboard<Long> leaderboard) {
        Pagination<Skin> pagination = new Pagination<Skin>()
                .setItemsPerPage(SKINS_PER_PAGE)
                .setTotalItems(leaderboard.count(Integer.MAX_VALUE));
        return pagination.getPage(page, (_) -> {
            List<Long> ids = leaderboard.page(SKINS_PER_PAGE, (page - 1) * SKINS_PER_PAGE).stream()
                    .map(Leaderboard.Ranked::id)
                    .toList();
            Map<Long, SkinRow> byId = this.getSkinRows(ids);
            PlayerOwnerCounts ownerCounts = new PlayerOwnerCounts(this.ownerRepository.uniqueOwners(CosmeticFamily.SKIN, ids), Map.of());
            return ids.stream()
                    .map(byId::get)
                    .filter(Objects::nonNull)
                    .map((skinRow) -> Skin.fromRow(skinRow, ownerCounts.skin(skinRow.getId())))
                    .toList();
        });
    }

    /**
     * Gets the skin image for the given skin.
     *
     * @param textureId  the texture id of the skin to get
     * @param textureUrl the texture url of the skin to get
     * @param upgrade    whether to upgrade legacy 64×32 skins to 64×64
     * @return the skin image
     */
    public byte[] getSkinTexture(String textureId, String textureUrl, boolean upgrade) {
        String cacheKey = textureId + ":" + upgrade;
        byte[] processed = this.processedTextureCache.getIfPresent(cacheKey);
        if (processed != null) {
            return processed;
        }
        return processedLoader.get(cacheKey, () -> {
            byte[] cached = this.processedTextureCache.getIfPresent(cacheKey);
            if (cached != null) {
                return cached;
            }
            byte[] skin = this.getRawSkinTexture(textureId, textureUrl);
            byte[] result = SkinUtils.fixTransparentSkin(upgrade ? SkinUtils.upgradeLegacySkin(textureId, skin) : skin);
            this.processedTextureCache.put(cacheKey, result);
            return result;
        });
    }

    private byte[] getRawSkinTexture(String textureId, String textureUrl) {
        return textureLoader.get(textureId, () -> {
            long start = System.currentTimeMillis();

            byte[] skinBytes = this.storageService.get(StorageService.Bucket.SKINS, textureId + ".png");
            if (skinBytes == null) {
                log.debug("Downloading skin image for skin {}", textureId);
                byte[] bytes = webRequest.request(textureUrl, this.textureRateLimiter).asBytes();
                boolean fallback = bytes == null;
                if (fallback) {
                    bytes = webRequest.request("https://textures.minecraft.net/texture/%s".formatted(DEFAULT_SKIN), this.textureRateLimiter).asBytes();
                    log.info("Skin not found for the texture {}, using fallback skin", textureId);
                    if (bytes == null) {
                        throw new IllegalStateException("Skin image for skin '%s' was not found".formatted(textureId));
                    }
                }
                log.debug("Downloaded skin image for skin {} in {}ms", textureId, System.currentTimeMillis() - start);

                if (!fallback) {
                    byte[] finalBytes = bytes;
                    Main.EXECUTOR.submit(() -> this.storageService.upload(StorageService.Bucket.SKINS, textureId + ".png", MediaType.IMAGE_PNG_VALUE, finalBytes));
                }
                skinBytes = bytes;
            }
            return skinBytes;
        });
    }

    /**
     * Validates the deterministic inputs of a skin render, before any work is done. Callers that honour
     * conditional requests must run this first, or an error response can carry the image's ETag and be
     * answered with a 304 on retry.
     *
     * @param skin     the skin to render
     * @param typeName the name of the part
     * @param size     the output size (height; width derived per part)
     * @return the parsed part
     */
    public Skin.SkinPart validateRenderRequest(Skin skin, String typeName, int size) {
        if (!renderingEnabled) {
            throw new BadRequestException("Skin rendering is currently disabled");
        }
        if (size < minPartSize || size > maxPartSize) {
            throw new BadRequestException("Invalid skin part size. Must be between " + minPartSize + " and " + maxPartSize);
        }

        Skin.SkinPart part = EnumUtils.getEnumConstant(Skin.SkinPart.class, typeName);
        if (part == null || !skin.supportsPart(part)) {
            throw new BadRequestException("Invalid or unsupported skin part: '%s'".formatted(typeName));
        }
        return part;
    }

    /**
     * Renders a skin part, optionally with a cape.
     * Canonical image is stored at max size; smaller requested sizes are produced by downscaling.
     * Cape rendering is only supported for {@code FULLBODY_ISO_FRONT} and {@code FULLBODY_ISO_BACK} parts.
     *
     * @param skin     the skin to render
     * @param typeName the name of the part
     * @param options  render options (overlay flag and optional cape)
     * @param size     the output size (height; width derived per type)
     * @return the rendered image as PNG bytes
     */
    public byte[] renderSkin(Skin skin, String typeName, RenderOptions options, int size) {
        Skin.SkinPart part = validateRenderRequest(skin, typeName, size);

        String baseKey = "%s-%s-%s-%s".formatted(Constants.RENDERER_VERSION, skin.getTextureId(), part.name(), options.renderOverlays());
        String sizeKey = options.cape() != null ? baseKey + "-" + options.cape().getTextureId() + "-" + size : baseKey + "-" + size;
        byte[] cached = cacheEnabled ? this.renderedSkinCache.getIfPresent(sizeKey) : null;
        if (cached != null) {
            MetricService.getMetric(SkinRenderMetric.class).recordHit();
            return cached;
        }

        // Warm the texture caches first so the render metric doesn't include storage reads or Mojang downloads.
        this.getSkinTexture(skin.getTextureId(), skin.getRawTextureUrl(), true);
        if (options.cape() != null) {
            CapeService.INSTANCE.getCapeTexture(options.cape());
        }

        long renderStart = System.currentTimeMillis();
        byte[] bytes = ImageUtils.imageToBytes(skin.render(part, size, options), 1);
        if (cacheEnabled) {
            this.renderedSkinCache.put(sizeKey, bytes);
        }
        MetricService.getMetric(SkinRenderMetric.class).recordMiss(System.currentTimeMillis() - renderStart);
        return bytes;
    }
}
