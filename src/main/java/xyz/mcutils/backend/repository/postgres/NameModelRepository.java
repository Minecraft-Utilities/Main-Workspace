package xyz.mcutils.backend.repository.postgres;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import xyz.mcutils.backend.common.NameModel;
import xyz.mcutils.backend.common.NameRanking;

import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Access to the trained username model and the sweep cursors that point into it.
 */
@Repository
public class NameModelRepository {
    public record Progress(NameRanking.Cursor cursor, long consumed, int passes) {}

    public record StoredModel(NameModel model, long trainedOn) {}

    private static final int TRAINING_PARTITIONS = 64;
    private static final int TRAINING_PARALLELISM = 2;

    private final JdbcClient jdbc;
    private final NameModelRowRepository modelRepository;
    private final NameModelProgressRowRepository progressRepository;
    private final Semaphore trainingPermits = new Semaphore(TRAINING_PARALLELISM);

    public NameModelRepository(JdbcClient jdbc, NameModelRowRepository modelRepository, NameModelProgressRowRepository progressRepository) {
        this.jdbc = jdbc;
        this.modelRepository = modelRepository;
        this.progressRepository = progressRepository;
    }

    /**
     * Feeds every tracked name of {@link NameModel#MIN_LENGTH} to {@link NameModel#MAX_LENGTH}
     * symbols to {@code trainer}.
     *
     * <p>The table is split into {@link #TRAINING_PARTITIONS} uuid ranges that are read
     * concurrently, so no single result holds more than a sixty-fourth of the names. At most
     * {@link #TRAINING_PARALLELISM} run at once, because each holds a pooled connection for minutes
     * and training must not starve the API.
     *
     * @return the number of names the model was trained on
     */
    public long train(NameModel.Trainer trainer) {
        AtomicLong names = new AtomicLong();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<?>> partitions = new ArrayList<>();
            for (int partition = 0; partition < TRAINING_PARTITIONS; partition++) {
                int index = partition;
                partitions.add(pool.submit(() -> {
                    trainPartition(index, trainer, names);
                    return null;
                }));
            }
            for (Future<?> partition : partitions) {
                partition.get();
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while training the name model", exception);
        } catch (ExecutionException exception) {
            throw new IllegalStateException("Failed to train the name model", exception.getCause());
        }
        return names.get();
    }

    private void trainPartition(int partition, NameModel.Trainer trainer, AtomicLong names) throws InterruptedException {
        this.trainingPermits.acquire();
        try {
            String low = partitionBound(partition);
            String high = partition + 1 < TRAINING_PARTITIONS ? partitionBound(partition + 1) : null;
            List<String> usernames = this.jdbc.sql("""
                            SELECT lower(username)
                            FROM players
                            WHERE uuid >= CAST(:low AS uuid) AND (CAST(:high AS uuid) IS NULL OR uuid < CAST(:high AS uuid))
                              AND char_length(username) BETWEEN :minLength AND :maxLength AND username ~ '^[A-Za-z0-9_]+$'
                            """)
                    .param("minLength", NameModel.MIN_LENGTH)
                    .param("maxLength", NameModel.MAX_LENGTH)
                    .param("low", low)
                    .param("high", high, Types.VARCHAR)
                    .query(String.class)
                    .list();
            for (String username : usernames) {
                trainer.add(username);
            }
            names.addAndGet(usernames.size());
        } finally {
            this.trainingPermits.release();
        }
    }

    private static String partitionBound(int partition) {
        return String.format("%02x000000-0000-0000-0000-000000000000", partition * 256 / TRAINING_PARTITIONS);
    }

    public Optional<StoredModel> findModel() {
        return this.modelRepository.findById((short) 1)
                .map(row -> new StoredModel(NameModel.fromBytes(row.getModel()), row.getTrainedOn()));
    }

    public void saveModel(NameModel model, long trainedOn) {
        this.jdbc.sql("""
                        INSERT INTO name_model (id, model, trained_on)
                        VALUES (1, :model, :trainedOn)
                        ON CONFLICT (id) DO NOTHING
                        """)
                .param("model", model.toBytes())
                .param("trainedOn", trainedOn)
                .update();
    }

    public Optional<Progress> findProgress(int length) {
        return this.progressRepository.findById((short) length)
                .map(row -> new Progress(new NameRanking.Cursor(row.getCost(), row.getLastName()), row.getConsumed(), row.getPasses()));
    }

    public void saveProgress(int length, Progress progress) {
        this.jdbc.sql("""
                        INSERT INTO name_model_progress (length, cost, last_name, consumed, passes)
                        VALUES (:length, :cost, :lastName, :consumed, :passes)
                        ON CONFLICT (length) DO UPDATE SET cost = EXCLUDED.cost, last_name = EXCLUDED.last_name,
                            consumed = EXCLUDED.consumed, passes = EXCLUDED.passes
                        """)
                .param("length", length)
                .param("cost", progress.cursor().cost())
                .param("lastName", progress.cursor().lastName())
                .param("consumed", progress.consumed())
                .param("passes", progress.passes())
                .update();
    }
}
