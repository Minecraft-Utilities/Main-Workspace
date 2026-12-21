package xyz.mcutils.backend.controller;

import io.swagger.v3.oas.annotations.Hidden;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import xyz.mcutils.backend.common.Pagination;
import xyz.mcutils.backend.model.domain.player.BasicPlayer;
import xyz.mcutils.backend.model.domain.player.PlayerType;
import xyz.mcutils.backend.model.domain.player.history.RecentUsernameChange;
import xyz.mcutils.backend.leaderboard.Leaderboard;
import xyz.mcutils.backend.leaderboard.LeaderboardRegistry;
import xyz.mcutils.backend.leaderboard.impl.player.PlayerListEntry;
import xyz.mcutils.backend.model.dto.request.PlayerViewRequest;
import xyz.mcutils.backend.model.dto.request.SubmitPlayersRequest;
import xyz.mcutils.backend.model.dto.response.SubmitPlayersResponse;
import xyz.mcutils.backend.model.persistence.postgres.PlayerRow;
import xyz.mcutils.backend.service.PlayerService;
import xyz.mcutils.backend.service.PlayerSubmitService;
import xyz.mcutils.backend.service.PlayerViewService;

import java.util.List;
import java.util.concurrent.TimeUnit;

@RestController
@RequestMapping(value = "/players")
@Tag(name = "Player Controller", description = "The Player Controller is used to get information about a player.")
public class PlayerController {
    private final PlayerService playerService;
    private final PlayerViewService playerViewService;
    private final PlayerSubmitService playerSubmitService;
    private final LeaderboardRegistry<Long> leaderboardRegistry;

    public PlayerController(PlayerService playerService, PlayerViewService playerViewService, PlayerSubmitService playerSubmitService,
                            @Qualifier("playerLeaderboards") LeaderboardRegistry<Long> leaderboardRegistry) {
        this.playerService = playerService;
        this.playerViewService = playerViewService;
        this.playerSubmitService = playerSubmitService;
        this.leaderboardRegistry = leaderboardRegistry;
    }

    @GetMapping(value = "/search", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<List<BasicPlayer>> searchPlayers(
            @Parameter(description = "The query to search for (username prefix, case-insensitive)", example = "ImFascinated") @RequestParam String query,
            @Parameter(description = "The type of player data to return", example = "basic") @RequestParam(defaultValue = "BASIC") PlayerType type) {
        List<PlayerRow> players = this.playerService.searchPlayers(query);
        List<BasicPlayer> entries = type == PlayerType.FULL ? List.copyOf(this.playerService.toFullPlayers(players)) : this.playerService.toBasicPlayers(players);
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(1, TimeUnit.MINUTES).cachePublic()).body(entries);
    }

    @GetMapping(value = "/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<BasicPlayer> getPlayer(
            @Parameter(description = "The UUID or Username of the player", example = "ImFascinated") @PathVariable String id,
            @Parameter(description = "The type of player data to return", example = "basic") @RequestParam(defaultValue = "BASIC") PlayerType type) {
        PlayerRow player = this.playerService.getPlayer(id);
        BasicPlayer result = type == PlayerType.FULL ? this.playerService.toFullPlayers(List.of(player)).getFirst() : this.playerService.toBasicPlayers(List.of(player)).getFirst();
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(1, TimeUnit.HOURS).cachePublic()).body(result);
    }

    /**
     * The latest username changes, newest first, to prefill the live name-changes page.
     */
    @GetMapping(value = "/name-changes", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<List<RecentUsernameChange>> getRecentNameChanges() {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(5, TimeUnit.MINUTES).cachePublic())
                .body(this.playerService.getRecentNameChanges());
    }

    @GetMapping(value = "", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Pagination.Page<PlayerListEntry>> getPlayerList(
            @Parameter(description = "The statistic to rank players by: MONTHLY_VIEWS, NAME_CHANGES or SUBMITTED_UUIDS", example = "MONTHLY_VIEWS")
            @RequestParam(defaultValue = "MONTHLY_VIEWS") String sort,
            @Parameter(description = "The page of the players list to get (20 players per page, up to page 50)", example = "1") @RequestParam(defaultValue = "1") int page) {
        Leaderboard<Long> leaderboard = this.leaderboardRegistry.get(sort);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(5, TimeUnit.MINUTES).cachePublic())
                .body(this.playerService.getPlayerList(leaderboard, page));
    }

    @PostMapping(value = "/submit", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<SubmitPlayersResponse> submitPlayers(@Parameter(description = "List of player UUIDs") @Valid @RequestBody SubmitPlayersRequest request) {
        int enqueued = this.playerSubmitService.submitPlayers(request.uuids(), request.submittedBy()).enqueued();
        return ResponseEntity.accepted().body(new SubmitPlayersResponse(enqueued));
    }

    @Hidden // no need for this to be public
    @PostMapping(value = "/count-view", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> countPlayerView(@Valid @RequestBody PlayerViewRequest request, HttpServletRequest httpRequest) {
        this.playerViewService.countView(request, httpRequest.getRemoteAddr());
        return ResponseEntity.ok().build();
    }
}