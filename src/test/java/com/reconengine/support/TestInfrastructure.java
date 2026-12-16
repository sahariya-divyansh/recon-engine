package com.reconengine.support;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.testcontainers.postgresql.PostgreSQLContainer;

@TestConfiguration(proxyBeanMethods = false)
public class TestInfrastructure {

    @Bean
    @ServiceConnection
    PostgreSQLContainer postgres() {
        return new PostgreSQLContainer("postgres:16-alpine")
                .withSharedMemorySize(1L << 30)
                .withCommand(
                        "postgres",
                        "-c",
                        "fsync=off",
                        "-c",
                        "max_connections=200",
                        // The same server tuning as docker-compose.yml; stock settings (128 MB buffers, 4 MB work_mem,
                        // 1 GB of WAL between checkpoints) make set-based steps spill and checkpoint constantly.
                        "-c",
                        "shared_buffers=1GB",
                        "-c",
                        "work_mem=64MB",
                        "-c",
                        "maintenance_work_mem=256MB",
                        "-c",
                        "max_wal_size=8GB",
                        "-c",
                        "checkpoint_timeout=30min",
                        "-c",
                        "effective_cache_size=4GB",
                        // Lets the benchmark report where database time goes, including SQL run inside triggers.
                        "-c",
                        "shared_preload_libraries=pg_stat_statements",
                        "-c",
                        "pg_stat_statements.track=all");
    }

    @Bean
    @Primary
    ToggleableFaultInjector faultInjector() {
        return new ToggleableFaultInjector();
    }
}
