package com.dissertation.loadbalancer.stratergy;

import com.dissertation.loadbalancer.model.DatabaseServer;
import com.dissertation.loadbalancer.model.Query;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

@Slf4j
@Component
public class RoundRobin implements LoadBalancerStratergy {

    private final List<DatabaseServer> servers;
    private final AtomicInteger currentIndex = new AtomicInteger(0);

    public RoundRobin(List<DatabaseServer> databaseServers) {
        this.servers = databaseServers;
        log.info("Round Robin  initialized with {} servers", servers.size());
    }

    @Override
    public DatabaseServer selectServer(Query query) {
        // Get only active servers
        List<DatabaseServer> activeServers = servers.stream()
                .filter(DatabaseServer::isActive)
                .collect(Collectors.toList());

        if (activeServers.isEmpty()) {
            throw new RuntimeException("No active database servers available!");
        }

        // RoundRobin selection
        int index = currentIndex.getAndIncrement() % activeServers.size();
        DatabaseServer selected = activeServers.get(index);

        log.info("Round Robin selected: {} (Index: {})", selected.getName(), index);
        return selected;
    }

    @Override
    public String getStrategyName() {
        return "Round Robin";
    }
}
