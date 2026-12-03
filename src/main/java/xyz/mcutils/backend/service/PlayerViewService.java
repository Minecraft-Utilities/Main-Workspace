package xyz.mcutils.backend.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import xyz.mcutils.backend.common.IPUtils;
import xyz.mcutils.backend.exception.impl.BadRequestException;
import xyz.mcutils.backend.model.dto.request.PlayerViewRequest;
import xyz.mcutils.backend.model.persistence.postgres.PlayerRow;
import xyz.mcutils.backend.model.token.turnstile.TurnstileResponse;
import xyz.mcutils.backend.repository.postgres.PlayerViewRepository;
import xyz.mcutils.backend.repository.postgres.PlayerViewRepository.ViewResult;

import java.time.Instant;

@Service
public class PlayerViewService {
    private static final String UNSET_IP_KEY = "set_me";

    private final PlayerService playerService;
    private final TurnstileService turnstileService;
    private final PlayerViewRepository playerViewRepository;
    private final String ipKey;

    /**
     * @throws IllegalStateException if the IP hashing key is blank or still the {@code set_me} placeholder,
     *                               which would leave the stored view hashes unkeyed
     */
    public PlayerViewService(
            PlayerService playerService,
            TurnstileService turnstileService,
            PlayerViewRepository playerViewRepository,
            @Value("${mc-utils.player-views.ip-salt}") String ipKey
    ) {
        if (ipKey == null || ipKey.isBlank() || ipKey.equals(UNSET_IP_KEY)) {
            throw new IllegalStateException("mc-utils.player-views.ip-salt must be set to a secret value");
        }
        this.playerService = playerService;
        this.turnstileService = turnstileService;
        this.playerViewRepository = playerViewRepository;
        this.ipKey = ipKey;
    }

    public ViewResult countView(PlayerViewRequest request, String ip) {
        byte[] ipHash = IPUtils.hashIp(ip, this.ipKey);
        TurnstileResponse turnstileResponse = this.turnstileService.validateToken(request.turnstileToken(), ip);
        if (!turnstileResponse.isSuccess()) {
            throw new BadRequestException("Invalid Turnstile Token");
        }
        PlayerRow player = this.playerService.getPlayer(request.playerQuery());
        return this.playerViewRepository.recordView(player.getPid(), ipHash, Instant.now());
    }
}
