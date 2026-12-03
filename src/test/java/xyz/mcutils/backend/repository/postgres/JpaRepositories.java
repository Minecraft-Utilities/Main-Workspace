package xyz.mcutils.backend.repository.postgres;

import jakarta.persistence.EntityManager;
import org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;

import javax.sql.DataSource;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Builds Spring Data repositories over a test database without a Spring context. The entity manager
 * factory validates every entity against the migrated schema, so a mapping that drifts from it fails here.
 * Reads run outside a transaction; tests that write through an entity manager open their own.
 */
public final class JpaRepositories {
    private static final Map<DataSource, JpaRepositories> INSTANCES = new ConcurrentHashMap<>();

    private final JpaRepositoryFactory factory;

    private JpaRepositories(DataSource dataSource) {
        LocalContainerEntityManagerFactoryBean entityManagerFactory = new LocalContainerEntityManagerFactoryBean();
        entityManagerFactory.setDataSource(dataSource);
        entityManagerFactory.setPackagesToScan("xyz.mcutils.backend.model.persistence");
        entityManagerFactory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        entityManagerFactory.setJpaPropertyMap(Map.of(
                "hibernate.physical_naming_strategy", CamelCaseToUnderscoresNamingStrategy.class.getName(),
                "hibernate.hbm2ddl.auto", "validate"));
        entityManagerFactory.afterPropertiesSet();
        EntityManager entityManager = SharedEntityManagerCreator.createSharedEntityManager(entityManagerFactory.getObject());
        this.factory = new JpaRepositoryFactory(entityManager);
    }

    public static JpaRepositories of(DataSource dataSource) {
        return INSTANCES.computeIfAbsent(dataSource, JpaRepositories::new);
    }

    public <T> T get(Class<T> repositoryType) {
        return this.factory.getRepository(repositoryType);
    }
}
