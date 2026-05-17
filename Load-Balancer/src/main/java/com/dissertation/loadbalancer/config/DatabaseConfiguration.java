package com.dissertation.loadbalancer.config;

import com.dissertation.loadbalancer.model.DatabaseServer;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.sql.DataSource;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;

@Slf4j
@Configuration
public class DatabaseConfiguration {

    @Value("${serv1.name}")   private String psg1;
    @Value("${serv1.url}")    private String server1Url;
    @Value("${serv1.pass}")   private String server1Password;
    @Value("${serv1.uname}")  private String psg1user;
    @Value("${serv1.pool-size}") private int server1PoolSize;
    @Value("${serv1.total-ram-gb:0.128}") private double server1RamGb;  // matches mem_limit: 128m

    @Value("${serv2.name}")   private String psg2;
    @Value("${serv2.url}")    private String server2Url;
    @Value("${serv2.uname}")  private String psg2user;
    @Value("${serv2.pass}")   private String server2Password;
    @Value("${serv2.pool-size}") private int server2PoolSize;
    @Value("${serv2.total-ram-gb:0.032}") private double server2RamGb;  // matches mem_limit: 32m

    @Value("${serv3.name}")   private String psg3;
    @Value("${serv3.url}")    private String server3Url;
    @Value("${serv3.uname}")  private String psg3user;
    @Value("${serv3.pass}")   private String server3Password;
    @Value("${serv3.pool-size}") private int server3PoolSize;
    @Value("${serv3.total-ram-gb:0.064}") private double server3RamGb;  // matches mem_limit: 64m

    @Value("${serv4.name}")   private String psg4;
    @Value("${serv4.url}")    private String server4Url;
    @Value("${serv4.uname}")  private String psg4user;
    @Value("${serv4.pass}")   private String server4Password;
    @Value("${serv4.pool-size}") private int server4PoolSize;
    @Value("${serv4.total-ram-gb:0.256}") private double server4RamGb;  // matches mem_limit: 256m

    @Value("${serv5.name}")   private String psg5;
    @Value("${serv5.url}")    private String server5Url;
    @Value("${serv5.uname}")  private String psg5user;
    @Value("${serv5.pass}")   private String server5Password;
    @Value("${serv5.pool-size}") private int server5PoolSize;
    @Value("${serv5.total-ram-gb:4.0}") private double server5RamGb;   // matches mem_limit: 4g

    @Bean
    public List<DatabaseServer> databaseServers() {
        log.info("🔧 Initializing database servers...");

        List<DatabaseServer> servers = new ArrayList<>();

        addIfNotNull(servers, createDatabaseServer(psg1, server1Url, psg1user, server1Password, server1PoolSize, server1RamGb, 0.25));
        addIfNotNull(servers, createDatabaseServer(psg2, server2Url, psg2user, server2Password, server2PoolSize, server2RamGb, 1.0));
        addIfNotNull(servers, createDatabaseServer(psg3, server3Url, psg3user, server3Password, server3PoolSize, server3RamGb, 1.0));
        addIfNotNull(servers, createDatabaseServer(psg4, server4Url, psg4user, server4Password, server4PoolSize, server4RamGb, 0.25));
        addIfNotNull(servers, createDatabaseServer(psg5, server5Url, psg5user, server5Password, server5PoolSize, server5RamGb, 4.0));

        log.info("✅ Total databases initialized: {}", servers.size());
        return servers;
    }

    private void addIfNotNull(List<DatabaseServer> list, DatabaseServer server) {
        if (server != null) list.add(server);
    }

    /**
     * @param totalRamGb  mirrors the mem_limit in docker-compose so the bidding
     *                    math works with realistic capacity numbers
     * @param cpuCores    mirrors the cpus limit in docker-compose (used as a
     *                    0-100 scale: 1 core = 100 "CPU units")
     */
    private DatabaseServer createDatabaseServer(String name, String url,
                                                String username, String password,
                                                int poolSize,
                                                double totalRamGb, double cpuCores) {
        try {
            log.info("Connecting to {} at {}", name, url);

            HikariConfig config = new HikariConfig();
            config.setJdbcUrl(url);
            config.setUsername(username);
            config.setPassword(password);
            config.setMaximumPoolSize(poolSize);
            config.setMinimumIdle(2);
            config.setConnectionTimeout(30000);
            config.setIdleTimeout(600000);
            config.setMaxLifetime(1800000);
            config.setPoolName(name + "-Pool");

            DataSource dataSource = new HikariDataSource(config);

            try (Connection conn = dataSource.getConnection()) {
                log.info("{} connected successfully", name);
            }

            DatabaseServer server = new DatabaseServer();
            server.setName(name);
            server.setUrl(url);
            server.setDataSource(dataSource);
            server.setActive(true);

            // Set realistic capacity from docker-compose values
            double totalCpuUnits = cpuCores * 100.0; // 1 core → 100 units
            server.setTotalCpu(totalCpuUnits);
            server.setAvailableCpu(totalCpuUnits);
            server.setTotalRam(totalRamGb);
            server.setAvailableRam(totalRamGb);

            log.info("  {} | RAM: {}GB | CPU: {} units ({}cores)",
                    name, totalRamGb, totalCpuUnits, cpuCores);

            return server;

        } catch (Exception e) {
            log.error("Failed to connect to {}: {}", name, e.getMessage());
            return null;
        }
    }
}