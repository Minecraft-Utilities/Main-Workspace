package xyz.mcutils.backend.controller;

import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.context.request.WebRequest;
import xyz.mcutils.backend.common.ConditionalResponses;
import xyz.mcutils.backend.common.ETags;
import xyz.mcutils.backend.common.Pagination;
import xyz.mcutils.backend.model.domain.cape.Cape;
import xyz.mcutils.backend.model.domain.cape.CapeOwnerEntry;
import xyz.mcutils.backend.model.domain.cape.impl.VanillaCape;
import xyz.mcutils.backend.service.CapeService;

import java.util.List;
import java.util.concurrent.TimeUnit;

@RestController
@RequestMapping(value = "/capes")
@Tag(name = "Cape Controller", description = "The Cape Controller is used to get cape images.")
public class CapeController {
    private final CapeService capeService;

    @Autowired
    public CapeController(CapeService capeService) {
        this.capeService = capeService;
    }

    @GetMapping(value = "", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<List<VanillaCape>> getCapes() {
        return ResponseEntity.ok().body(this.capeService.getCapes());
    }

    @GetMapping(value = "/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<VanillaCape> getCape(@Parameter(description = "The cape ID, texture ID, or the UUID or username of a player", example = "ImFascinated") @PathVariable String id) {
        return ResponseEntity.ok().body(this.capeService.getCape(id));
    }

    @GetMapping(value = "/{id}/owners", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Pagination.Page<CapeOwnerEntry>> getCapeOwners(
            @Parameter(description = "The cape ID, texture ID, or the UUID or username of a player", example = "ImFascinated") @PathVariable String id,
            @Parameter(description = "The page of owners to get (24 per page)", example = "1") @RequestParam(required = false, defaultValue = "1") int page,
            @Parameter(description = "The sort order", schema = @Schema(allowableValues = {"newest", "oldest", "username"})) @RequestParam(required = false, defaultValue = "newest") String sort,
            @Parameter(description = "Only list owners whose username starts with this (case-insensitive)", example = "Imf") @RequestParam(required = false) String q) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(5, TimeUnit.MINUTES).cachePublic())
                .body(this.capeService.getPaginatedOwners(id, page, sort, q));
    }

    @GetMapping(value = "/{query}/texture.png", produces = MediaType.IMAGE_PNG_VALUE)
    public ResponseEntity<byte[]> getCapeTexture(@Parameter(description = "The UUID or Username of the player or the capes's texture id", example = "dbc21e222528e30dc88445314f7be6ff12d3aeebc3c192054fba7e3b3f8c77b1") @PathVariable String query, WebRequest webRequest) {
        Cape<?> cape = VanillaCape.fromRow(this.capeService.getCapeByQuery(query));
        String etag = ETags.of(cape.getTextureId());
        CacheControl cacheControl = CacheControl.maxAge(365, TimeUnit.DAYS).cachePublic();
        ResponseEntity<byte[]> notModified = ConditionalResponses.notModified(webRequest, etag, cacheControl);
        if (notModified != null) {
            return notModified;
        }
        byte[] bytes = this.capeService.getCapeTexture(cape);
        return ResponseEntity.ok().eTag(etag).cacheControl(cacheControl).body(bytes);
    }

    @GetMapping(value = "/{query}/{part}.png", produces = MediaType.IMAGE_PNG_VALUE)
    public ResponseEntity<byte[]> getCapePart(@Parameter(description = "The UUID or Username of the player or the cape's texture id", example = "dbc21e222528e30dc88445314f7be6ff12d3aeebc3c192054fba7e3b3f8c77b1") @PathVariable String query, @Parameter(description = "The part of the cape", schema = @Schema(example = "front")) @PathVariable String part, @Parameter(description = "The size of the image (height; width derived per part)", example = "768") @RequestParam(required = false, defaultValue = "768") int size, WebRequest webRequest) {
        Cape<?> cape = VanillaCape.fromRow(this.capeService.getCapeByQuery(query));
        this.capeService.validateRenderRequest(cape, part, size);
        String etag = ETags.of(cape.getTextureId(), part, size);
        CacheControl cacheControl = CacheControl.maxAge(365, TimeUnit.DAYS).cachePublic();
        ResponseEntity<byte[]> notModified = ConditionalResponses.notModified(webRequest, etag, cacheControl);
        if (notModified != null) {
            return notModified;
        }
        byte[] bytes = this.capeService.renderCape(cape, part, size);
        return ResponseEntity.ok().eTag(etag).cacheControl(cacheControl).contentType(MediaType.IMAGE_PNG).body(bytes);
    }
}