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
import xyz.mcutils.backend.model.domain.server.MinecraftServer;
import xyz.mcutils.backend.model.domain.server.Platform;
import xyz.mcutils.backend.model.domain.serverregistry.ServerRegistryEntry;
import xyz.mcutils.backend.model.dto.response.ServerBlockedResponse;
import xyz.mcutils.backend.model.persistence.redis.CachedMinecraftServer;
import xyz.mcutils.backend.service.MojangService;
import xyz.mcutils.backend.service.ServerRegistryService;
import xyz.mcutils.backend.service.ServerService;

import java.util.Base64;
import java.util.List;
import java.util.concurrent.TimeUnit;

@RestController
@RequestMapping(value = "/servers")
@Tag(name = "Server Controller", description = "The Server Controller is used to get information about a server.")
public class ServerController {

    private final ServerService serverService;
    private final ServerRegistryService serverRegistryService;
    private final MojangService mojangService;

    @Autowired
    public ServerController(ServerService serverService, ServerRegistryService serverRegistryService, MojangService mojangService) {
        this.serverService = serverService;
        this.serverRegistryService = serverRegistryService;
        this.mojangService = mojangService;
    }

    @GetMapping(value = "", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<List<ServerRegistryEntry>> getServers(@Parameter(description = "The query to search for", example = "WildNetwork") @RequestParam String query) {
        List<ServerRegistryEntry> entries = this.serverRegistryService.searchEntries(query);
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(1, TimeUnit.MINUTES).cachePublic()).body(entries);
    }

    @GetMapping(value = "/{platform}/{hostname}", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CachedMinecraftServer> getServer(@PathVariable String platform, @PathVariable String hostname) {
        CachedMinecraftServer server = serverService.getServer(platform, hostname);
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(1, TimeUnit.HOURS).cachePublic()).body(server);
    }

    @GetMapping(value = "/{hostname}/icon.png", produces = MediaType.IMAGE_PNG_VALUE)
    public ResponseEntity<byte[]> getServerIcon(@Parameter(description = "The hostname and port of the server", example = "aetheria.cc") @PathVariable String hostname, WebRequest webRequest) {
        String faviconBase64 = serverService.getServerFaviconBase64(hostname);
        String etag = ETags.of(faviconBase64);
        CacheControl cacheControl = CacheControl.maxAge(6, TimeUnit.HOURS).cachePublic();
        ResponseEntity<byte[]> notModified = ConditionalResponses.notModified(webRequest, etag, cacheControl);
        if (notModified != null) {
            return notModified;
        }
        byte[] favicon = Base64.getDecoder().decode(faviconBase64);
        return ResponseEntity.ok().eTag(etag).cacheControl(cacheControl).contentType(MediaType.IMAGE_PNG).body(favicon);
    }

    @GetMapping(value = "/{platform}/{hostname}/preview.png", produces = MediaType.IMAGE_PNG_VALUE)
    public ResponseEntity<byte[]> getServerPreview(@Parameter(description = "The platform of the server", schema = @Schema(implementation = Platform.class)) @PathVariable String platform, @Parameter(description = "The hostname and port of the server", example = "aetheria.cc") @PathVariable String hostname, @Parameter(description = "The size of the image", example = "768") @RequestParam(required = false, defaultValue = "768") int size, WebRequest webRequest) {
        serverService.validatePreviewRequest(size);
        CachedMinecraftServer cachedServer = serverService.getServer(platform, hostname);
        MinecraftServer server = cachedServer.getServer();
        String etag = serverService.getServerPreviewEtag(server, size);
        CacheControl cacheControl = CacheControl.maxAge(6, TimeUnit.HOURS).cachePublic();
        ResponseEntity<byte[]> notModified = ConditionalResponses.notModified(webRequest, etag, cacheControl);
        if (notModified != null) {
            return notModified;
        }
        byte[] preview = serverService.getServerPreview(cachedServer, platform, size);
        return ResponseEntity.ok().eTag(etag).cacheControl(cacheControl).contentType(MediaType.IMAGE_PNG).body(preview);
    }

    @GetMapping(value = "/blocked/{hostname}", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ServerBlockedResponse> getServerBlockedStatus(@Parameter(description = "The hostname of the server", example = "aetheria.cc") @PathVariable String hostname) {
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(1, TimeUnit.MINUTES).cachePublic()).body(new ServerBlockedResponse(this.mojangService.isServerBlocked(hostname)));
    }
}
