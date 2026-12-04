package xyz.mcutils.backend.common.redis;

import org.springframework.data.redis.RedisSystemException;
import org.springframework.data.redis.connection.stream.ByteRecord;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;

/**
 * Redis Streams queue with one consumer group, plus a per-key dedupe string
 * ({@code queueName + "-ids:" + dedupeKey}) that rejects items already queued or in flight.
 * <p>
 * Delivery is at-least-once: a delivered entry stays pending until {@link #ack}. Pending entries idle longer than
 * the visibility timeout are claimed by the next read, so a consumer that dies mid-batch loses nothing, and
 * leaving an entry unacked is how a caller retries it. The dedupe key is released at ack, and each key carries
 * its own TTL so a lost entry cannot block its key forever.
 * <p>
 * Producers and consumers use separate templates: a blocking read occupies its connection until it returns, so
 * enqueues and size checks must never share one with it.
 */
public final class RedisQueue {

    public static final Duration DEFAULT_VISIBILITY_TIMEOUT = Duration.ofMinutes(5);

    private static final Duration DEDUPE_TTL = Duration.ofHours(24);
    private static final String GROUP = "workers";
    private static final String PAYLOAD_FIELD = "payload";
    private static final String DEDUPE_FIELD = "key";

    // Servers that enforce key declaration reject keys built inside a script, so every dedupe key travels in KEYS.
    // SET NX decides per item, so two concurrent enqueues of one key cannot both add it.
    private static final RedisScript<Long> ENQUEUE_SCRIPT = new DefaultRedisScript<>("""
            local added = 0
            for i = 2, #ARGV, 2 do
                if redis.call('SET', KEYS[i / 2 + 1], '1', 'NX', 'EX', ARGV[1]) then
                    redis.call('XADD', KEYS[1], '*', 'payload', ARGV[i], 'key', ARGV[i + 1])
                    added = added + 1
                end
            end
            return added
            """, Long.class);

    // Acking, deleting and releasing the dedupe key together keeps a crash from leaving a key with no entry.
    private static final RedisScript<Long> ACK_SCRIPT = new DefaultRedisScript<>("""
            for i = 2, #ARGV, 2 do
                redis.call('XACK', KEYS[1], ARGV[1], ARGV[i])
                redis.call('XDEL', KEYS[1], ARGV[i])
                redis.call('DEL', KEYS[i / 2 + 1])
            end
            return 1
            """, Long.class);

    @SuppressWarnings("rawtypes")
    private static final RedisScript<List> CLAIM_SCRIPT = new DefaultRedisScript<>("""
            local result = redis.call('XAUTOCLAIM', KEYS[1], ARGV[1], ARGV[2], ARGV[3], '0-0', 'COUNT', ARGV[4])
            return result[2]
            """, List.class);

    private final RedisTemplate<String, String> producer;
    private final RedisTemplate<String, String> consumer;
    private final String streamKey;
    private final byte[] streamKeyBytes;
    private final String dedupePrefix;
    private final String consumerName;
    private final Duration visibilityTimeout;

    public RedisQueue(RedisTemplate<String, String> producer, RedisTemplate<String, String> consumer, String queueName) {
        this(producer, consumer, queueName, defaultConsumerName(), DEFAULT_VISIBILITY_TIMEOUT);
    }

    /**
     * @param consumerName stable across restarts so a restarted instance resumes its own pending entries
     */
    public RedisQueue(RedisTemplate<String, String> producer, RedisTemplate<String, String> consumer, String queueName,
                      String consumerName, Duration visibilityTimeout) {
        this.producer = Objects.requireNonNull(producer, "producer");
        this.consumer = Objects.requireNonNull(consumer, "consumer");
        this.streamKey = Objects.requireNonNull(queueName, "queueName");
        this.streamKeyBytes = queueName.getBytes(StandardCharsets.UTF_8);
        this.dedupePrefix = queueName + "-ids:";
        this.consumerName = Objects.requireNonNull(consumerName, "consumerName");
        this.visibilityTimeout = Objects.requireNonNull(visibilityTimeout, "visibilityTimeout");
        createGroup();
    }

    /**
     * Atomically enqueues the items whose dedupe keys are not already queued or in flight.
     */
    public EnqueueResult enqueue(List<QueueItem> items) {
        if (items == null || items.isEmpty()) {
            return EnqueueResult.EMPTY;
        }
        String[] args = new String[1 + items.size() * 2];
        args[0] = String.valueOf(DEDUPE_TTL.toSeconds());
        List<String> keys = new ArrayList<>(1 + items.size());
        keys.add(streamKey);
        for (int i = 0; i < items.size(); i++) {
            args[1 + i * 2] = items.get(i).payload();
            args[2 + i * 2] = items.get(i).dedupeKey();
            keys.add(dedupePrefix + items.get(i).dedupeKey());
        }
        Long added = producer.execute(ENQUEUE_SCRIPT, keys, (Object[]) args);
        int enqueued = added == null ? 0 : added.intValue();
        return new EnqueueResult(enqueued, items.size() - enqueued);
    }

    /**
     * Returns up to {@code batchSize} entries. Entries abandoned by another consumer past the visibility timeout
     * come first; otherwise blocks until a new entry arrives or {@code emptyTimeout} elapses. Every returned entry
     * must be passed to {@link #ack} once finished, or it is delivered again.
     */
    public Optional<List<Delivery>> blockingTakeBatch(int batchSize, Duration emptyTimeout) {
        if (batchSize <= 0) {
            return Optional.empty();
        }
        List<Delivery> claimed = claimStale(batchSize);
        if (!claimed.isEmpty()) {
            return Optional.of(claimed);
        }
        List<ByteRecord> records = consumer.execute((RedisCallback<List<ByteRecord>>) connection -> connection.streamCommands().xReadGroup(
                Consumer.from(GROUP, consumerName),
                StreamReadOptions.empty().count(batchSize).block(emptyTimeout),
                StreamOffset.create(streamKeyBytes, ReadOffset.lastConsumed())));
        if (records == null || records.isEmpty()) {
            return Optional.empty();
        }
        List<Delivery> batch = new ArrayList<>(records.size());
        for (ByteRecord record : records) {
            Map<String, String> fields = new HashMap<>();
            record.getValue().forEach((field, value) -> fields.put(
                    new String(field, StandardCharsets.UTF_8), new String(value, StandardCharsets.UTF_8)));
            batch.add(new Delivery(record.getId().getValue(), fields.get(PAYLOAD_FIELD), fields.get(DEDUPE_FIELD)));
        }
        return Optional.of(batch);
    }

    /**
     * Completes deliveries: removes them from the stream and releases their dedupe keys so the same key can be
     * enqueued again.
     */
    public void ack(Collection<Delivery> deliveries) {
        if (deliveries == null || deliveries.isEmpty()) {
            return;
        }
        String[] args = new String[1 + deliveries.size() * 2];
        args[0] = GROUP;
        List<String> keys = new ArrayList<>(1 + deliveries.size());
        keys.add(streamKey);
        int index = 1;
        for (Delivery delivery : deliveries) {
            args[index++] = delivery.id();
            args[index++] = delivery.dedupeKey();
            keys.add(dedupePrefix + delivery.dedupeKey());
        }
        producer.execute(ACK_SCRIPT, keys, (Object[]) args);
    }

    /**
     * Entries not yet acknowledged: undelivered ones plus those in flight.
     */
    public long size() {
        Long size = producer.execute((RedisCallback<Long>) connection -> connection.streamCommands().xLen(streamKeyBytes));
        return size != null ? size : 0L;
    }

    @SuppressWarnings("unchecked")
    private List<Delivery> claimStale(int batchSize) {
        List<List<Object>> entries = producer.execute(CLAIM_SCRIPT, List.of(streamKey), GROUP, consumerName,
                String.valueOf(visibilityTimeout.toMillis()), String.valueOf(batchSize));
        if (entries == null || entries.isEmpty()) {
            return List.of();
        }
        List<Delivery> claimed = new ArrayList<>(entries.size());
        for (List<Object> entry : entries) {
            List<Object> flatFields = (List<Object>) entry.get(1);
            Map<String, String> fields = new HashMap<>();
            for (int i = 0; i + 1 < flatFields.size(); i += 2) {
                fields.put((String) flatFields.get(i), (String) flatFields.get(i + 1));
            }
            claimed.add(new Delivery((String) entry.get(0), fields.get(PAYLOAD_FIELD), fields.get(DEDUPE_FIELD)));
        }
        return claimed;
    }

    private void createGroup() {
        try {
            producer.execute((RedisCallback<String>) connection -> connection.streamCommands()
                    .xGroupCreate(streamKeyBytes, GROUP, ReadOffset.from("0"), true));
        } catch (RedisSystemException exception) {
            if (!isBusyGroup(exception)) {
                throw exception;
            }
        }
    }

    private static boolean isBusyGroup(Throwable error) {
        for (Throwable current = error; current != null; current = current.getCause()) {
            if (current.getMessage() != null && current.getMessage().contains("BUSYGROUP")) {
                return true;
            }
        }
        return false;
    }

    private static String defaultConsumerName() {
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (UnknownHostException exception) {
            return "consumer";
        }
    }

    public record QueueItem(String payload, String dedupeKey) {
        public QueueItem {
            Objects.requireNonNull(payload, "payload");
            Objects.requireNonNull(dedupeKey, "dedupeKey");
        }

        public static QueueItem of(String payload) {
            return new QueueItem(payload, payload);
        }
    }

    /**
     * A delivered stream entry; {@code id} is what {@link #ack} needs.
     */
    public record Delivery(String id, String payload, String dedupeKey) {
    }

    public record EnqueueResult(int enqueued, int alreadyQueued) {
        public static final EnqueueResult EMPTY = new EnqueueResult(0, 0);
    }
}
