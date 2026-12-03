package xyz.mcutils.backend.exception;

import com.clickhouse.client.api.ClientException;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;

class ExceptionControllerAdviceTest {
    private final ExceptionControllerAdvice advice = new ExceptionControllerAdvice();
    private final HttpServletResponse response = mock(HttpServletResponse.class);

    @Test
    void clickHouseFailureIsServiceUnavailable() {
        ResponseEntity<?> entity = this.advice.handleClickHouse(new ClientException("connection refused"), this.response);

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, entity.getStatusCode());
    }

    @Test
    void clickHouseFailureWrappedByAnotherExceptionIsStillServiceUnavailable() {
        Exception wrapped = new IllegalStateException("could not read", new ClientException("timeout"));

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, this.advice.handleException(wrapped, this.response).getStatusCode());
    }

    @Test
    void otherFailuresStayInternalErrors() {
        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, this.advice.handleException(new IllegalStateException("bug"), this.response).getStatusCode());
    }
}
