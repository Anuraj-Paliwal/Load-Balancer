package com.dissertation.loadbalancer.controller;

import com.dissertation.loadbalancer.model.DatabaseServer;
import com.dissertation.loadbalancer.model.Query;
import com.dissertation.loadbalancer.model.QueryResult;
import com.dissertation.loadbalancer.service.LoadBalanceService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@RestController
@RequestMapping("/api")
public class Controller_For_Queries {

    private final LoadBalanceService loadBalancerService;
    private final List<DatabaseServer> servers;  // NEW: For metrics

    public Controller_For_Queries(LoadBalanceService loadBalancerService,
                                  List<DatabaseServer> servers) {
        this.loadBalancerService = loadBalancerService;
        this.servers = servers;
    }

    @PostMapping("/query")
    public ResponseEntity<QueryResult> executeQuery(@RequestBody Query query) {
        log.info("📨 Query received: {}", query.getSql());

        if (query.getSql() == null || query.getSql().trim().isEmpty()) {
            QueryResult error = new QueryResult();
            error.setSuccess(false);
            error.setMessage("Query cannot be empty (SQL)");
            return ResponseEntity.badRequest().body(error);
        }

        QueryResult result = loadBalancerService.routeQuery(query);

        return ResponseEntity.ok(result);
    }

    @GetMapping("/health")
    public ResponseEntity<String> healthCheck() {
        return ResponseEntity.ok("Load Balancer is running!");
    }

    // NEW: Get Stackelberg game metrics
    @GetMapping("/metrics")
    public ResponseEntity<Map<String, Object>> getMetrics() {
        Map<String, Object> metrics = new HashMap<>();

        // Overall system metrics
        double totalBalance = servers.stream()
                .mapToDouble(DatabaseServer::getBalance)
                .sum();

        double avgCapacity = servers.stream()
                .filter(DatabaseServer::isActive)
                .mapToDouble(DatabaseServer::getCurrentCapacityUtilization)
                .average()
                .orElse(0.0);

        int totalQueries = servers.stream()
                .mapToInt(DatabaseServer::getQueriesProcessed)
                .sum();

        metrics.put("totalServerProfit", totalBalance);
        metrics.put("averageCapacityUtilization", avgCapacity * 100);
        metrics.put("totalQueriesProcessed", totalQueries);

        // Per-server metrics
        Map<String, Map<String, Object>> serverMetrics = new HashMap<>();
        for (DatabaseServer server : servers) {
            Map<String, Object> serverData = new HashMap<>();
            serverData.put("balance", server.getBalance());
            serverData.put("capacityUtilization", server.getCurrentCapacityUtilization() * 100);
            serverData.put("queriesProcessed", server.getQueriesProcessed());
            serverData.put("avgResponseTime", server.getAverageResponseTime());
            serverData.put("resourcesConsumed", server.getTotalResourcesConsumed());

            serverMetrics.put(server.getName(), serverData);
        }

        metrics.put("servers", serverMetrics);

        return ResponseEntity.ok(metrics);
    }
}