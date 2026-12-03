package xyz.mcutils.backend.config;

import com.clickhouse.client.api.Client;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import xyz.mcutils.backend.common.clickhouse.ClickHouseMigrator;

import javax.sql.DataSource;

@Configuration
@EnableConfigurationProperties(ClickHouseProperties.class)
public class ClickHouseConfig {

    /**
     * Builds the ClickHouse client and brings the schema up to date before handing it out, so no
     * consumer can hold a client that talks to an outdated schema. The Postgres data source is only
     * used for the migration lock.
     */
    @Bean(destroyMethod = "close")
    public Client clickHouseClient(ClickHouseProperties properties, DataSource dataSource) {
        Client client = new Client.Builder()
                .addEndpoint(properties.url())
                .setUsername(properties.username())
                .setPassword(properties.password())
                .setDefaultDatabase(properties.database())
                .setConnectTimeout(properties.connectTimeoutMs())
                .setSocketTimeout(properties.socketTimeoutMs())
                .setMaxConnections(properties.maxConnections())
                .compressServerResponse(true)
                .useHttpCompression(true)
                .build();
        try {
            new ClickHouseMigrator(client, dataSource, "classpath:db/clickhouse/V*.sql", properties.longQueryTimeoutMs()).migrate();
        } catch (RuntimeException exception) {
            client.close();
            throw exception;
        }
        return client;
    }
}
