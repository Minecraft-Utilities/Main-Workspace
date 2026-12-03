package xyz.mcutils.backend.repository.postgres;

import jakarta.persistence.Converter;
import jakarta.persistence.Entity;
import org.flywaydb.core.Flyway;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.cfg.AvailableSettings;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Testcontainers
class SchemaMigrationTest {
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18-alpine");
    private static final UUID TOP_SUBMITTER = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID SECOND_SUBMITTER = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final UUID NON_SUBMITTER = UUID.fromString("00000000-0000-0000-0000-000000000003");

    private static PGSimpleDataSource dataSource;
    private static JdbcTemplate jdbc;

    @BeforeAll
    static void migrate() {
        POSTGRES.start();
        dataSource = new PGSimpleDataSource();
        dataSource.setUrl(POSTGRES.getJdbcUrl());
        dataSource.setUser(POSTGRES.getUsername());
        dataSource.setPassword(POSTGRES.getPassword());
        jdbc = new JdbcTemplate(dataSource);

        flyway("72").migrate();
        seedOldSchema();
        flyway(null).migrate();
    }

    @AfterAll
    static void stop() {
        POSTGRES.stop();
    }

    private static Flyway flyway(String target) {
        var configuration = Flyway.configure()
                .dataSource(dataSource)
                .locations("classpath:db/migration")
                .initSql("SET idle_in_transaction_session_timeout = 0")
                .configuration(Map.of("flyway.postgresql.transactional.lock", "false"));
        if (target != null) {
            configuration.target(target);
        }
        return configuration.load();
    }

    private static void seedOldSchema() {
        jdbc.update("INSERT INTO skins (texture_id, model, legacy, unique_owners, first_seen) "
                + "VALUES (decode(repeat('ab', 32), 'hex'), 'DEFAULT', false, 7, now())");
        jdbc.update("INSERT INTO capes (name, texture_id, unique_owners, current_owners, first_seen) "
                + "VALUES ('Migrator', decode(repeat('cd', 32), 'hex'), 3, 2, now())");
        insertOldPlayer(TOP_SUBMITTER, "TopSubmitter", 40);
        insertOldPlayer(SECOND_SUBMITTER, "SecondSubmitter", 5);
        insertOldPlayer(NON_SUBMITTER, "NonSubmitter", 0);
        jdbc.update("INSERT INTO player_monthly_views (player_id, views) VALUES (?, 12)", TOP_SUBMITTER);
    }

    private static void insertOldPlayer(UUID id, String username, long submittedUuids) {
        jdbc.update("INSERT INTO players (id, username, legacy_account, submitted_uuids, skin_id, cape_id, first_seen) "
                + "VALUES (?, ?, false, ?, (SELECT id FROM skins LIMIT 1), (SELECT id FROM capes LIMIT 1), now())",
                id, username, submittedUuids);
    }

    @Test
    void everyPlayerGetsAnIdentityPidAndKeepsItsUuid() {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT pid, uuid, username FROM players WHERE uuid IN (?, ?, ?) ORDER BY pid",
                TOP_SUBMITTER, SECOND_SUBMITTER, NON_SUBMITTER);

        assertEquals(3, rows.size());
        rows.forEach((row) -> assertNotNull(row.get("pid")));
        assertEquals(3, rows.stream().map((row) -> row.get("pid")).distinct().count());
        assertEquals(
                List.of(TOP_SUBMITTER, SECOND_SUBMITTER, NON_SUBMITTER),
                rows.stream().map((row) -> (UUID) row.get("uuid")).sorted().toList());
    }

    @Test
    void primaryKeyIsPidAndUuidIsUnique() {
        List<String> primaryKey = jdbc.queryForList(
                "SELECT a.attname FROM pg_index i JOIN pg_attribute a ON a.attrelid = i.indrelid AND a.attnum = ANY (i.indkey) "
                        + "WHERE i.indrelid = 'players'::regclass AND i.indisprimary", String.class);
        assertEquals(List.of("pid"), primaryKey);

        List<String> uniqueUuid = jdbc.queryForList(
                "SELECT a.attname FROM pg_index i JOIN pg_attribute a ON a.attrelid = i.indrelid AND a.attnum = ANY (i.indkey) "
                        + "WHERE i.indrelid = 'players'::regclass AND i.indisunique AND NOT i.indisprimary", String.class);
        assertTrue(uniqueUuid.contains("uuid"));

        Long newPid = jdbc.queryForObject(
                "INSERT INTO players (uuid, username, legacy_account, skin_id, first_seen) "
                        + "VALUES (gen_random_uuid(), 'Fresh', false, (SELECT id FROM skins LIMIT 1), now()) RETURNING pid",
                Long.class);
        assertNotNull(newPid);
    }

    @Test
    void submissionsAreCopiedOnlyForPositiveCounts() {
        Map<UUID, Long> submissions = JdbcClient.create(dataSource)
                .sql("SELECT p.uuid, s.uuids FROM player_submissions s JOIN players p ON p.pid = s.pid "
                        + "WHERE p.uuid IN (:first, :second, :third)")
                .param("first", TOP_SUBMITTER)
                .param("second", SECOND_SUBMITTER)
                .param("third", NON_SUBMITTER)
                .query((resultSet, rowNumber) -> Map.entry((UUID) resultSet.getObject("uuid"), resultSet.getLong("uuids")))
                .list()
                .stream()
                .collect(java.util.stream.Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));

        assertEquals(Map.of(TOP_SUBMITTER, 40L, SECOND_SUBMITTER, 5L), submissions);
        assertFalse(columnExists("players", "submitted_uuids"));
    }

    @Test
    void newTablesExistAndSweepIsSeeded() {
        for (String table : List.of("player_submissions", "player_view_ips", "player_monthly_views", "refresh_hot",
                "refresh_sweep", "refresh_sweep_checkpoints", "player_monthly_views_old")) {
            assertTrue(tableExists(table), table);
        }
        assertTrue(columnExists("player_monthly_views", "pid"));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM refresh_sweep WHERE id = 1 AND pass = 1 AND cursor_pid = 0", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM player_monthly_views_old", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM player_monthly_views", Integer.class));
    }

    @Test
    void ownerCountColumnsAreGoneAndTriggersAreRemoved() {
        assertFalse(columnExists("skins", "unique_owners"));
        assertFalse(columnExists("capes", "unique_owners"));
        assertFalse(columnExists("capes", "current_owners"));
        assertTrue(columnExists("skins", "first_seen_using_player_id"));

        assertEquals(0, jdbc.queryForObject(
                "SELECT count(*) FROM pg_trigger WHERE NOT tgisinternal AND tgrelid::regclass::text IN ("
                        + "'players', 'player_skin_adoptions', 'player_cape_adoptions', 'player_view_events', 'username_change_events')",
                Integer.class));
        assertEquals(0, jdbc.queryForObject(
                "SELECT count(*) FROM pg_proc WHERE proname LIKE 'fn\\_%' ESCAPE '\\'", Integer.class));
    }

    @Test
    void repositoriesRunAgainstTheMigratedSchema() {
        PlayerIdRepository identities = new PlayerIdRepository(JdbcClient.create(dataSource));
        Map<UUID, Long> pids = identities.findPidsByUuids(List.of(TOP_SUBMITTER, SECOND_SUBMITTER));
        assertEquals(2, pids.size());
        assertEquals("TopSubmitter", identities.findByPids(List.of(pids.get(TOP_SUBMITTER))).get(pids.get(TOP_SUBMITTER)).username());

        PlayerSubmissionRepository submissions = new PlayerSubmissionRepository(JdbcClient.create(dataSource));
        long fresh = jdbc.queryForObject(
                "INSERT INTO players (uuid, username, legacy_account, skin_id, first_seen) "
                        + "VALUES (gen_random_uuid(), 'Submitter', false, (SELECT id FROM skins LIMIT 1), now()) RETURNING pid",
                Long.class);
        submissions.increment(fresh, 3);
        submissions.increment(fresh, 4);
        assertEquals(7, submissions.countFor(fresh));
    }

    @Test
    void hibernateValidatesEveryEntityAgainstTheMigratedSchema() {
        StandardServiceRegistry registry = new StandardServiceRegistryBuilder()
                .applySetting(AvailableSettings.JAKARTA_JDBC_URL, POSTGRES.getJdbcUrl())
                .applySetting(AvailableSettings.JAKARTA_JDBC_USER, POSTGRES.getUsername())
                .applySetting(AvailableSettings.JAKARTA_JDBC_PASSWORD, POSTGRES.getPassword())
                .applySetting(AvailableSettings.HBM2DDL_AUTO, "validate")
                .applySetting(AvailableSettings.PHYSICAL_NAMING_STRATEGY,
                        "org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy")
                .build();
        try {
            MetadataSources sources = new MetadataSources(registry);
            var scanner = new ClassPathScanningCandidateComponentProvider(false);
            scanner.addIncludeFilter(new AnnotationTypeFilter(Entity.class));
            scanner.addIncludeFilter(new AnnotationTypeFilter(Converter.class));
            int mapped = 0;
            for (BeanDefinition definition : scanner.findCandidateComponents("xyz.mcutils.backend.model.persistence")) {
                sources.addAnnotatedClassName(definition.getBeanClassName());
                mapped++;
            }
            assertTrue(mapped > 0);
            sources.buildMetadata().buildSessionFactory().close();
        } finally {
            StandardServiceRegistryBuilder.destroy(registry);
        }
    }

    private static boolean tableExists(String table) {
        return jdbc.queryForObject("SELECT to_regclass(?) IS NOT NULL", Boolean.class, "public." + table);
    }

    private static boolean columnExists(String table, String column) {
        return jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_name = ? AND column_name = ?)",
                Boolean.class, table, column);
    }
}
