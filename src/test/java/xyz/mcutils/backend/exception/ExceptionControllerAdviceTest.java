package xyz.mcutils.backend.exception;

import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;

class ExceptionControllerAdviceTest {
    private final ExceptionControllerAdvice advice = new ExceptionControllerAdvice();
    private final HttpServletResponse response = mock(HttpServletResponse.class);

    @Test
    void otherFailuresStayInternalErrors() {
        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, this.advice.handleException(new IllegalStateException("bug"), this.response).getStatusCode());
    }
}
