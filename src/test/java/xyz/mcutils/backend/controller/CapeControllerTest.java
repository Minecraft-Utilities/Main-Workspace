package xyz.mcutils.backend.controller;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import xyz.mcutils.backend.common.OwnerPages;
import xyz.mcutils.backend.config.CacheProperties;
import xyz.mcutils.backend.exception.ExceptionControllerAdvice;
import xyz.mcutils.backend.leaderboard.impl.cape.top.TopCapesLeaderboard;
import xyz.mcutils.backend.model.persistence.postgres.PlayerRow;
import xyz.mcutils.backend.model.persistence.postgres.SkinRow;
import xyz.mcutils.backend.repository.clickhouse.OwnerRepository;
import xyz.mcutils.backend.repository.postgres.CapeRepository;
import xyz.mcutils.backend.repository.postgres.PlayerIdRepository;
import xyz.mcutils.backend.repository.postgres.PlayerRepository;
import xyz.mcutils.backend.service.CapeService;
import xyz.mcutils.backend.service.PlayerService;
import xyz.mcutils.backend.service.StorageService;

import java.time.Instant;
import java.util.UUID;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * A player without a cape has no cape resource: every route that resolves a cape by player answers 404.
 */
class CapeControllerTest {
    private static final String PLAYER = "Steve";

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        PlayerService playerService = mock(PlayerService.class);
        PlayerRow capeless = new PlayerRow(UUID.randomUUID(), PLAYER, false, mock(SkinRow.class), null, Instant.EPOCH);
        when(playerService.getPlayer(PLAYER)).thenReturn(capeless);
        CapeService capeService = new CapeService(mock(StorageService.class), playerService, mock(CapeRepository.class),
                mock(PlayerRepository.class), mock(OwnerRepository.class), mock(PlayerIdRepository.class), mock(OwnerPages.class),
                mock(TopCapesLeaderboard.class), null, mock(PlatformTransactionManager.class), new CacheProperties(false), false, 200);
        this.mockMvc = MockMvcBuilders.standaloneSetup(new CapeController(capeService))
                .setControllerAdvice(new ExceptionControllerAdvice())
                .build();
    }

    @Test
    void thePlayerCapeIsNotFound() throws Exception {
        this.mockMvc.perform(get("/capes/" + PLAYER))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Player has no cape"));
    }

    @Test
    void thePlayerCapeTextureIsNotFound() throws Exception {
        this.mockMvc.perform(get("/capes/" + PLAYER + "/texture.png")).andExpect(status().isNotFound());
    }

    @Test
    void thePlayerCapeOwnersAreNotFound() throws Exception {
        this.mockMvc.perform(get("/capes/" + PLAYER + "/owners")).andExpect(status().isNotFound());
    }
}
