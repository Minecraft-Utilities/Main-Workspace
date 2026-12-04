package xyz.mcutils.backend.controller;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import xyz.mcutils.backend.model.domain.player.history.RecentUsernameChange;
import xyz.mcutils.backend.service.PlayerService;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class PlayerControllerTest {
    @Test
    void nameChangesAreServedFromTheLiteralPathNotThePlayerLookup() throws Exception {
        PlayerService playerService = mock(PlayerService.class);
        UUID playerId = UUID.randomUUID();
        when(playerService.getRecentNameChanges()).thenReturn(List.of(new RecentUsernameChange(playerId, "New", "Old", Instant.EPOCH)));
        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(new PlayerController(playerService, null, null, null)).build();

        mockMvc.perform(get("/players/name-changes"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].newUsername").value("New"))
                .andExpect(jsonPath("$[0].previousUsername").value("Old"));

        verify(playerService, never()).getPlayer("name-changes");
    }
}
