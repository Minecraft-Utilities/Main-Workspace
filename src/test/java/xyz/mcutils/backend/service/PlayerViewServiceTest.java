package xyz.mcutils.backend.service;

import org.junit.jupiter.api.Test;
import xyz.mcutils.backend.common.IPUtils;
import xyz.mcutils.backend.exception.impl.BadRequestException;
import xyz.mcutils.backend.model.dto.request.PlayerViewRequest;
import xyz.mcutils.backend.model.persistence.postgres.PlayerRow;
import xyz.mcutils.backend.model.token.turnstile.TurnstileResponse;
import xyz.mcutils.backend.repository.postgres.PlayerViewRepository;
import xyz.mcutils.backend.repository.postgres.PlayerViewRepository.ViewResult;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PlayerViewServiceTest {
    private static final String KEY = "a-real-secret";
    private static final String IP = "203.0.113.9";

    private final PlayerService playerService = mock(PlayerService.class);
    private final TurnstileService turnstileService = mock(TurnstileService.class);
    private final PlayerViewRepository repository = mock(PlayerViewRepository.class);
    private final PlayerViewService service = new PlayerViewService(playerService, turnstileService, repository, KEY);

    @Test
    void anUnsetOrBlankKeyFailsStartup() {
        for (String key : new String[] {null, "", "  ", "set_me"}) {
            assertThrows(IllegalStateException.class,
                    () -> new PlayerViewService(playerService, turnstileService, repository, key));
        }
    }

    @Test
    void anInvalidTurnstileTokenIsRejectedWithoutLookingUpThePlayer() {
        TurnstileResponse invalid = new TurnstileResponse();
        invalid.setSuccess(false);
        when(turnstileService.validateToken("token", IP)).thenReturn(invalid);

        assertThrows(BadRequestException.class, () -> service.countView(new PlayerViewRequest("Notch", "token"), IP));
        verify(playerService, never()).getPlayer(any());
        verify(repository, never()).recordView(eq(1L), any(), any());
    }

    @Test
    void aValidViewIsRecordedUnderTheKeyedHashOfTheAddress() {
        TurnstileResponse valid = new TurnstileResponse();
        valid.setSuccess(true);
        when(turnstileService.validateToken("token", IP)).thenReturn(valid);
        PlayerRow player = mock(PlayerRow.class);
        when(player.getPid()).thenReturn(42L);
        when(playerService.getPlayer("Notch")).thenReturn(player);
        when(repository.recordView(eq(42L), any(), any(Instant.class))).thenReturn(ViewResult.COUNTED);

        assertEquals(ViewResult.COUNTED, service.countView(new PlayerViewRequest("Notch", "token"), IP));

        verify(repository).recordView(eq(42L), eq(IPUtils.hashIp(IP, KEY)), any(Instant.class));
    }
}
