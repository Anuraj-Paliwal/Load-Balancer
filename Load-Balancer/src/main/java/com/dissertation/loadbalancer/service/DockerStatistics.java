package com.dissertation.loadbalancer.service;
import com.dissertation.loadbalancer.model.DatabaseServer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Slf4j
@Service
public class DockerStatistics {

    private final List<DatabaseServer> servers;

    public DockerStatistics(List<DatabaseServer> databaseServers) {
        this.servers = databaseServers;
    }

    /**
     * Update resources every 5 seconds
     */
    @Scheduled(fixedRate = 5000)
    public void updateAllServerResources() {
        for (DatabaseServer server : servers) {
            try {
                updateServerResources(server);
            } catch (Exception e) {
                log.error("Failed to update resources for {}: {}", server.getName(), e.getMessage());
            }
        }
    }

    /**
     * Get real-time stats from Docker container
     */
    private void updateServerResources(DatabaseServer server) {
        try {
            String containerName = getContainerName(server.getName());

            ProcessBuilder pb = new ProcessBuilder(
                    "docker", "stats", containerName,
                    "--no-stream",
                    "--format", "{{.CPUPerc}},{{.MemUsage}},{{.MemPerc}}"
            );

            Process process = pb.start();
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream())
            );

            String line = reader.readLine();
            if (line != null && !line.isBlank()) {
                parseDockerStats(server, line);
            } else {
                log.warn("No Docker stats returned for container: {}", containerName);
            }

            process.waitFor();
            updateConnectionCount(server);

        } catch (Exception e) {
            log.error("Error getting Docker stats for {}: {}", server.getName(), e.getMessage());
        }
    }

    /**
     * Parse Docker stats output
     * Format: "12.34%,1.5GiB / 8GiB,18.75%"
     */
    private void parseDockerStats(DatabaseServer server, String statsLine) {
        try {
            String[] parts = statsLine.split(",");

            // CPU Usage (e.g., "12.34%")
            double cpuPercent = Double.parseDouble(parts[0].replace("%", "").trim());

            // Memory Usage (e.g., "1.5GiB / 8GiB")
            String memUsage = parts[1].trim();
            Pattern memPattern = Pattern.compile("([0-9.]+)([A-Za-z]+)\\s*/\\s*([0-9.]+)([A-Za-z]+)");
            Matcher matcher = memPattern.matcher(memUsage);

            if (matcher.find()) {
                double usedMem = convertToGB(Double.parseDouble(matcher.group(1)), matcher.group(2));
                double totalMem = convertToGB(Double.parseDouble(matcher.group(3)), matcher.group(4));
                double availableMem = totalMem - usedMem;

                // BUG FIX: Was calling server.AvailRAM() and server.AvailCPU() which don't exist.
                // Must use the correct setter methods: updateAvailableRam / updateAvailableCpu
                server.updateAvailableRam(availableMem);
                server.updateAvailableCpu(100.0 - cpuPercent);

                log.debug("{} - CPU Used: {:.2f}%, RAM Available: {:.2f}GB / {:.2f}GB",
                        server.getName(), cpuPercent, availableMem, totalMem);
            }

        } catch (Exception e) {
            log.error("Failed to parse Docker stats '{}' for {}: {}", statsLine, server.getName(), e.getMessage());
        }
    }

    /**
     * Get active connection count from PostgreSQL
     */
    private void updateConnectionCount(DatabaseServer server) {
        String sql = "SELECT count(*) FROM pg_stat_activity WHERE state = 'active'";

        try (var conn = server.getDataSource().getConnection();
             var stmt = conn.createStatement();
             var rs = stmt.executeQuery(sql)) {

            if (rs.next()) {
                int activeConnections = rs.getInt(1);
                server.getActiveConnections().set(activeConnections);
                log.debug("{} - Active Connections: {}", server.getName(), activeConnections);
            }

        } catch (Exception e) {
            log.error("Failed to get connection count for {}: {}", server.getName(), e.getMessage());
        }
    }

    /**
     * Convert memory units to GB
     */
    private double convertToGB(double value, String unit) {
        return switch (unit.toUpperCase()) {
            case "B"        -> value / (1024.0 * 1024.0 * 1024.0);
            case "KB", "KIB" -> value / (1024.0 * 1024.0);
            case "MB", "MIB" -> value / 1024.0;
            case "GB", "GIB" -> value;
            default -> value;
        };
    }

    /**
     * BUG FIX: Container names in docker-compose.yml are "postgres-server-1/2/3"
     * but this was previously mapping to "pgs1/pgs2/pgs3" — Docker stats
     * silently returned nothing for every server, so resource tracking was dead.
     *
     * Match the container_name values in docker-compose.yml exactly.
     */
    private String getContainerName(String serverName) {
        return switch (serverName) {
            case "Server-1" -> "postgres-server-1";
            case "Server-2" -> "postgres-server-2";
            case "Server-3" -> "postgres-server-3";
            case "Server-4" -> "postgres-server-4";
            case "Server-5" -> "postgres-server-5";
            default -> serverName.toLowerCase().replace("server-", "postgres-server-");
        };
    }
}