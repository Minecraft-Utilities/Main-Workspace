package xyz.mcutils.backend.controller;

import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;
import org.jetbrains.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.context.request.WebRequest;
import xyz.mcutils.backend.common.ConditionalResponses;
import xyz.mcutils.backend.common.ETags;
import xyz.mcutils.backend.common.EnumUtils;
import xyz.mcutils.backend.common.Pagination;
import xyz.mcutils.backend.common.renderer.RenderOptions;
import xyz.mcutils.backend.leaderboard.LeaderboardRegistry;
import xyz.mcutils.backend.model.domain.cape.impl.VanillaCape;
import xyz.mcutils.backend.model.domain.skin.Skin;
import xyz.mcutils.backend.model.domain.skin.SkinOwnerEntry;
import xyz.mcutils.backend.service.CapeService;
import xyz.mcutils.backend.service.SkinService;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

@RestController
@RequestMapping(value = "/skins")
@Tag(name = "Skin Controller", description = "The Skin Controller is used to get skin images.")
@Slf4j
public class SkinController {
    private final SkinService skinService;
    private final CapeService capeService;
    private final LeaderboardRegistry<Long> skinLeaderboards;

    @Autowired
    public SkinController(SkinService skinService, CapeService capeService,
                          @Qualifier("skinLeaderboards") LeaderboardRegistry<Long> skinLeaderboards) {
        this.skinService = skinService;
        this.capeService = capeService;
        this.skinLeaderboards = skinLeaderboards;
    }

    @GetMapping(value = "", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Pagination.Page<Skin>> getSkins(
            @Parameter(description = "The page of skins to get", example = "1") @RequestParam(required = false, defaultValue = "1") int page,
            @Parameter(description = "The sort order", schema = @Schema(allowableValues = {"TRENDING", "LATEST", "TOP"})) @RequestParam(required = false, defaultValue = "TRENDING") String sort) {
        return ResponseEntity.ok().body(this.skinService.getPaginatedSkins(page, this.skinLeaderboards.get(sort.toUpperCase())));
    }

    @GetMapping(value = "/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Skin> getSkin(@Parameter(description = "The skin ID, texture ID, or the UUID or username of a player", example = "ImFascinated") @PathVariable String id) {
        return ResponseEntity.ok().body(skinService.getSkin(id));
    }

    @GetMapping(value = "/{id}/owners", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Pagination.Page<SkinOwnerEntry>> getSkinOwners(
            @Parameter(description = "The skin ID, texture ID, or the UUID or username of a player", example = "ImFascinated") @PathVariable String id,
            @Parameter(description = "The page of owners to get (24 per page)", example = "1") @RequestParam(required = false, defaultValue = "1") int page,
            @Parameter(description = "The sort order", schema = @Schema(allowableValues = {"newest", "oldest", "username"})) @RequestParam(required = false, defaultValue = "newest") String sort,
            @Parameter(description = "Only list owners whose username starts with this (case-insensitive)", example = "Imf") @RequestParam(required = false) String q) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(5, TimeUnit.MINUTES).cachePublic())
                .body(this.skinService.getPaginatedOwners(id, page, sort, q));
    }

    @GetMapping(value = "/{query}/texture.png", produces = MediaType.IMAGE_PNG_VALUE)
    public ResponseEntity<byte[]> getPlayerSkinTexture(@Parameter(description = "The UUID or Username of the player or the skin's texture id", example = "ImFascinated") @PathVariable String query, @Parameter(description = "Whether to upgrade the skin to the modern format", example = "true") @RequestParam(required = false, defaultValue = "true") boolean upgrade, WebRequest webRequest) {
        Skin skin = Skin.fromRow(this.skinService.getSkinByQuery(query));
        String etag = ETags.of(skin.getTextureId(), upgrade);
        CacheControl cacheControl = CacheControl.maxAge(365, TimeUnit.DAYS).cachePublic();
        ResponseEntity<byte[]> notModified = ConditionalResponses.notModified(webRequest, etag, cacheControl);
        if (notModified != null) {
            return notModified;
        }
        byte[] texture = skinService.getSkinTexture(skin.getTextureId(), skin.getRawTextureUrl(), upgrade);
        return ResponseEntity.ok().eTag(etag).cacheControl(cacheControl).contentType(MediaType.IMAGE_PNG).body(texture);
    }

    @GetMapping(value = "/{query}/{type}.png", produces = MediaType.IMAGE_PNG_VALUE)
    public ResponseEntity<byte[]> getPlayerSkin(@Parameter(description = "The UUID or Username of the player", example = "ImFascinated") @PathVariable String query, @Parameter(description = "The part of the skin", schema = @Schema(implementation = Skin.SkinPart.class)) @PathVariable String type, @Parameter(description = "The size of the image (height; width derived per part)", example = "768") @RequestParam(required = false, defaultValue = "768") int size, @Parameter(description = "Whether to render the skin overlay (skin layers)", example = "true") @RequestParam(required = false, defaultValue = "true") boolean overlays, @Parameter(description = "The texture ID of a cape to render alongside the skin (only applies to full-body isometric parts)") @RequestParam(required = false) @Nullable String capeId, WebRequest webRequest) {
        Skin skin = Skin.fromRow(this.skinService.getSkinByQuery(query));
        VanillaCape cape = (capeId != null && !capeId.trim().isEmpty()) ? VanillaCape.fromRow(this.capeService.getCapeByQuery(capeId)) : null;
        this.skinService.validateRenderRequest(skin, type, size);
        String etag = ETags.of(skin.getTextureId(), skin.getModel(), type, overlays, size, cape == null ? null : cape.getTextureId());
        CacheControl cacheControl = CacheControl.maxAge(365, TimeUnit.DAYS).cachePublic();
        ResponseEntity<byte[]> notModified = ConditionalResponses.notModified(webRequest, etag, cacheControl);
        if (notModified != null) {
            return notModified;
        }
        RenderOptions options = new RenderOptions(overlays, cape);
        byte[] bytes = skinService.renderSkin(skin, type, options, size);

        ResponseEntity.BodyBuilder response = ResponseEntity.ok()
                .eTag(etag)
                .cacheControl(cacheControl)
                .contentType(MediaType.IMAGE_PNG);
        Skin.SkinPart part = EnumUtils.getEnumConstant(Skin.SkinPart.class, type);
        this.skinService.findPlayerUsernameForSkinQuery(query).ifPresent(username -> {
            if (part != null) {
                ContentDisposition disposition = ContentDisposition.inline()
                        .filename(Skin.partFileName(username, part), StandardCharsets.UTF_8)
                        .build();
                response.header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString());
            }
        });
        return response.body(bytes);
    }
}