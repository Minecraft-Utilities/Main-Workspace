package xyz.mcutils.backend.common;

import lombok.experimental.UtilityClass;
import org.jspecify.annotations.Nullable;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.context.request.WebRequest;

/**
 * Builds the 304 responses for handlers that serve images keyed by a strong ETag.
 */
@UtilityClass
public class ConditionalResponses {
    /**
     * Checks the request against the ETag of the representation the caller would return.
     *
     * @param webRequest   the current request
     * @param etag         the strong ETag the 200 response would carry
     * @param cacheControl the cache policy the 200 response would carry, repeated on the 304
     * @return the 304 response, or null when the caller should return the representation
     */
    @Nullable
    public static <T> ResponseEntity<T> notModified(WebRequest webRequest, String etag, CacheControl cacheControl) {
        if (!webRequest.checkNotModified(etag)) {
            return null;
        }
        return ResponseEntity.status(HttpStatus.NOT_MODIFIED)
                .eTag(etag)
                .cacheControl(cacheControl)
                .build();
    }
}
