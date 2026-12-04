package xyz.mcutils.backend.repository.redis;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.RedisOperations;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.SessionCallback;
import org.springframework.stereotype.Repository;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;
import xyz.mcutils.backend.config.RedisConfig;
import xyz.mcutils.backend.model.domain.player.history.RecentUsernameChange;

import java.util.List;

/**
 * The newest username changes as a capped Redis list, newest first, so the name-changes page can prefill
 * without a database query.
 *
 * <p>The list is a best-effort cache of what was broadcast: Redis failures are logged and never
 * propagate, so a Redis outage cannot fail a player update.
 */
@Repository
@Slf4j
public class RecentNameChangeRepository {
    public static final String KEY = "recent:name-changes";
    public static final int LIMIT = 50;

    private final RedisTemplate<String, String> redis;
    private final JsonMapper jsonMapper;

    public RecentNameChangeRepository(@Qualifier(RedisConfig.RANKING_TEMPLATE) RedisTemplate<String, String> redis, JsonMapper jsonMapper) {
        this.redis = redis;
        this.jsonMapper = jsonMapper;
    }

    /**
     * Adds the change at the head of the list and trims the list to {@link #LIMIT}, in one pipelined call.
     */
    public void push(RecentUsernameChange usernameChange) {
        try {
            String json = this.jsonMapper.writeValueAsString(usernameChange);
            this.redis.executePipelined(new SessionCallback<Object>() {
                @Override
                @SuppressWarnings({"unchecked", "rawtypes"})
                public Object execute(RedisOperations operations) throws DataAccessException {
                    operations.opsForList().leftPush(KEY, json);
                    operations.opsForList().trim(KEY, 0, LIMIT - 1);
                    return null;
                }
            });
        } catch (RuntimeException exception) {
            log.warn("Failed to record recent name change for {}", usernameChange.playerId(), exception);
        }
    }

    /**
     * The recorded changes, newest first. Empty when Redis cannot be read; an entry that cannot be parsed
     * is skipped.
     */
    public List<RecentUsernameChange> getRecent() {
        List<String> entries;
        try {
            entries = this.redis.opsForList().range(KEY, 0, LIMIT - 1);
        } catch (RuntimeException exception) {
            log.warn("Failed to read recent name changes", exception);
            return List.of();
        }
        if (entries == null) {
            return List.of();
        }
        return entries.stream().map(this::parse).filter(java.util.Objects::nonNull).toList();
    }

    private RecentUsernameChange parse(String json) {
        try {
            return this.jsonMapper.readValue(json, RecentUsernameChange.class);
        } catch (JacksonException exception) {
            log.warn("Skipping unreadable recent name change entry", exception);
            return null;
        }
    }
}
