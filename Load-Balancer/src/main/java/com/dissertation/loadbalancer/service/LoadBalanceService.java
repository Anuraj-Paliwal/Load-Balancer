package com.dissertation.loadbalancer.service;

import com.dissertation.loadbalancer.model.DatabaseServer;
import com.dissertation.loadbalancer.model.Query;
import com.dissertation.loadbalancer.model.Query.QueryStatus;
import com.dissertation.loadbalancer.model.QueryResult;
import com.dissertation.loadbalancer.stratergy.LoadBalancerStratergy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Core orchestration service for the Stackelberg load balancer.
 *
 * Responsibilities:
 *   1. Assign a unique ID and arrival timestamp to each incoming query.
 *   2. Delegate server selection to the configured {@link LoadBalancerStratergy}.
 *   3. Reserve server resources before execution and release them after.
 *   4. Execute the query via {@link QueryExecutionService}.
 *   5. Settle the financial transaction (record profit/loss on the server).
 *   6. Return a fully-populated {@link QueryResult} to the caller.
 *
 * All exceptions are caught and converted to error results so the REST
 * controller always receives a well-formed response.
 */
@Service
public class LoadBalanceService {

    private static final Logger logger = LoggerFactory.getLogger(LoadBalanceService.class);

    private final List<DatabaseServer>   servers;
    private final QueryExecutionService  queryExecutionService;
    private final LoadBalancerStratergy  strategy;

    // ── Constructor ───────────────────────────────────────────────────────────

    public LoadBalanceService(List<DatabaseServer> servers,
                              QueryExecutionService queryExecutionService,
                              LoadBalancerStratergy strategy) {
        this.servers               = servers;
        this.queryExecutionService = queryExecutionService;
        this.strategy              = strategy;
        logger.info("LoadBalanceService initialized with {} servers using {} strategy",
                servers.size(), strategy.getStrategyName());
    }

    // =========================================================================
    // Public API
    // =========================================================================

    /**
     * Routes a query through the full Stackelberg pipeline:
     * assign metadata → select server → reserve → execute → settle → release.
     *
     * @param query the incoming query (SQL must be non-null and non-empty)
     * @return a {@link QueryResult} describing success or failure
     */
    public QueryResult routeQuery(Query query) {
        logger.info(" Routing query using {}: {}", strategy.getStrategyName(), query.getSql());

        // Assign identity and arrival metadata
        if (query.getQueryId() == null || query.getQueryId().isBlank()) {
            query.setQueryId(UUID.randomUUID().toString());
        }
        if (query.getArrivalTime() == null) {
            query.setArrivalTime(LocalDateTime.now());
        }
        query.setStatus(QueryStatus.RECEIVED);

        try {
            // ── Server selection ──────────────────────────────────────────────
            DatabaseServer selectedServer = strategy.selectServer(query);

            if (selectedServer == null) {
                return createErrorResult(query, "No server available or willing to accept query");
            }

            query.setSelectedServer(selectedServer.getName());
            query.setStatus(QueryStatus.EXECUTING);
            logger.info(" Query routed to server: {}", selectedServer.getName());

            // ── Execute and settle ────────────────────────────────────────────
            return executeAndSettle(selectedServer, query);

        } catch (Exception e) {
            logger.error(" Query routing failed: {}", e.getMessage());
            query.setStatus(QueryStatus.FAILED);
            return createErrorResult(query, "Load balancing failed: " + e.getMessage());
        }
    }

    // =========================================================================
    // Execution and financial settlement
    // =========================================================================

    /**
     * Reserves resources on the selected server, executes the query, then
     * records the resulting profit/loss and releases the reserved resources.
     *
     * The resource reservation/release cycle ensures the server's in-memory
     * capacity counters remain accurate throughout execution, which in turn
     * keeps subsequent Stackelberg bids well-calibrated.
     *
     * @param server the server chosen by the strategy
     * @param query  the query to execute (with cost estimates already set)
     * @return a populated {@link QueryResult}
     */
// FIXED
    private QueryResult executeAndSettle(DatabaseServer server, Query query) {
        double requiredCpu    = query.getEstimatedCPU();
        double requiredMemory = query.getEstimatedMemory();

        // Atomic check-and-reserve — returns false if another thread just filled capacity
        boolean reserved = server.reserveResources(requiredCpu, requiredMemory);
        if (!reserved) {
            logger.warn("Reservation failed on {}, re-routing...", server.getName());
            return routeQuery(query); // recursive retry
        }

        QueryResult result;
        try {
            result = queryExecutionService.executeQuery(server, query);
        } finally {
            server.releaseResources(requiredCpu, requiredMemory);
        }

        double offeredReward = query.getOfferedReward();
        double actualCost    = query.getEstimatedCost();
        server.recordProfit(offeredReward, actualCost);

        logger.info("Settlement: Server {} profit={}", server.getName(), offeredReward - actualCost);

        if (result.isSuccess()) {
            query.setStatus(Query.QueryStatus.COMPLETED);
        } else {
            query.setStatus(Query.QueryStatus.FAILED);
        }

        return result;
    }

    // =========================================================================
    // Error helpers
    // =========================================================================

    /**
     * Builds a failed {@link QueryResult} without touching server state.
     * Used for pre-execution failures (no server found, validation errors, etc.).
     */
    private QueryResult createErrorResult(Query query, String errorMessage) {
        QueryResult result = new QueryResult();
        result.setSuccess(false);
        result.setQueryId(query.getQueryId());
        result.setMessage(errorMessage);
        result.setErrorMessage(errorMessage);
        return result;
    }
}