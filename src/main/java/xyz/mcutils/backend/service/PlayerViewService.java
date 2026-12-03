package xyz.mcutils.backend.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import xyz.mcutils.backend.common.IPUtils;
import xyz.mcutils.backend.exception.impl.BadRequestException;
import xyz.mcutils.backend.model.dto.request.PlayerViewRequest;
import xyz.mcutils.backend.model.persistence.postgres.PlayerRow;
import xyz.mcutils.backend.model.token.turnstile.TurnstileResponse;
import xyz.mcutils.backend.repository.postgres.PlayerViewRepository;

import java.time.Instant;

@Service
public class PlayerViewService {

    @Value("${mc-utils.player-views.auth-token}")
    public String authToken;

    @Value("${mc-utils.player-views.ip-salt}")
    public String ipSalt;

    private final PlayerService playerService;
    private final TurnstileService turnstileService;
    private final PlayerViewRepository playerViewRepository;

    public PlayerViewService(PlayerService playerService, TurnstileService turnstileService, PlayerViewRepository playerViewRepository) {
        this.playerService = playerService;
        this.turnstileService = turnstileService;
        this.playerViewRepository = playerViewRepository;
    }

    public void countView(PlayerViewRequest request, String ip) {
        if (authToken == null) {
            throw new IllegalStateException("Player view auth token has not been set");
        }

        byte[] ipHash = IPUtils.hashIp(ip, ipSalt);
        TurnstileResponse turnstileResponse = this.turnstileService.validateToken(request.turnstileToken(), ip);
        if (!turnstileResponse.isSuccess()) {
            throw new BadRequestException("Invalid Turnstile Token");
        }
        PlayerRow player = this.playerService.getPlayer(request.playerQuery());
        this.playerViewRepository.recordView(player.getPid(), ipHash, Instant.now());
    }
}
