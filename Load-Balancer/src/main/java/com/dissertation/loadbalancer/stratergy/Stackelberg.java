//package com.dissertation.loadbalancer.stratergy;
//
//import com.dissertation.loadbalancer.model.DatabaseServer;
//import com.dissertation.loadbalancer.model.DatabaseServer.ServerBid;
//import com.dissertation.loadbalancer.model.Query;
//import lombok.extern.slf4j.Slf4j;
//import org.springframework.stereotype.Component;
//
//import java.util.Comparator;
//import java.util.List;
//import java.util.regex.Pattern;
//import java.util.stream.Collectors;
//
//@Slf4j
//@Component
//public class Stackelberg implements LoadBalancerStratergy {
//
//    private final List<DatabaseServer> servers;
//
//    private static final double GAMMA = 0.6;
//    private static final int    MAX_ESCALATION_ITERATIONS = 3;
//    private static final double REWARD_ESCALATION_FACTOR  = 1.5;
//
//    // Pre-compiled patterns — evaluated once at class load, not per query
//    private static final Pattern JOIN_PATTERN      = Pattern.compile("\\bJOIN\\b");
//    private static final Pattern SUBQUERY_PATTERN  = Pattern.compile("\\bSELECT\\b");
//    private static final Pattern AGGREGATE_PATTERN = Pattern.compile("\\b(COUNT|SUM|AVG|MIN|MAX|GROUP\\s+BY|HAVING)\\b");
//    private static final Pattern SORT_PATTERN      = Pattern.compile("\\bORDER\\s+BY\\b");
//    private static final Pattern DISTINCT_PATTERN  = Pattern.compile("\\bDISTINCT\\b");
//    private static final Pattern LIMIT_PATTERN     = Pattern.compile("\\bLIMIT\\s+\\d+\\b");
//    private static final Pattern WHERE_PATTERN     = Pattern.compile("\\bWHERE\\b");
//    private static final Pattern WRITE_PATTERN     = Pattern.compile("^(INSERT|UPDATE|DELETE|CREATE|DROP|ALTER|TRUNCATE)");
//
//    private volatile double maxComplexity = 0.3;
//
//    public Stackelberg(List<DatabaseServer> servers) {
//        this.servers = servers;
//        log.info("Stackelberg Strategy initialized with {} servers", servers.size());
//    }
//
//    @Override
//    public DatabaseServer selectServer(Query query) {
//        log.info("Starting Stackelberg routing for query: {}", query.getSql());
//
//        try {
//            prepareQueryForAuction(query);
//
//            DatabaseServer selectedServer = selectOptimalServer(query);
//
//            if (selectedServer == null) {
//                throw new RuntimeException("No server available or willing to accept query");
//            }
//
//            query.setSelectedServer(selectedServer.getName());
//            query.setStatus(Query.QueryStatus.EXECUTING);
//
//            log.info("Stackelberg selected: {}", selectedServer.getName());
//            return selectedServer;
//
//        } catch (Exception e) {
//            log.error("Stackelberg routing failed: {}", e.getMessage());
//            query.setStatus(Query.QueryStatus.FAILED);
//            throw new RuntimeException("Stackelberg selection failed: " + e.getMessage());
//        }
//    }
//
//    @Override
//    public String getStrategyName() {
//        return "Stackelberg Game Theory";
//    }
//
//    // ── PHASE 1: LEADER'S MOVE — estimate cost and set reward ────────────────
//
//    private void prepareQueryForAuction(Query query) {
//        estimateQueryResources(query);
//
//        if (query.getComplexityFactor() > maxComplexity) {
//            maxComplexity = query.getComplexityFactor();
//        }
//
//        double finalReward = query.calculateFinalReward(maxComplexity);
//        query.setOfferedReward(finalReward);
//        query.setStatus(Query.QueryStatus.BIDDING);
//
//        log.info("Query auction prepared: Cost={:.3f}, Reward={:.3f}, Complexity={:.2f}, CPU={:.2f}, RAM={:.4f}GB",
//                query.getEstimatedCost(), finalReward, query.getComplexityFactor(),
//                query.getEstimatedCPU(), query.getEstimatedMemory());
//    }
//
//    /**
//     * Structural SQL estimator — no DB round-trip, no string-length proxy.
//     *
//     * CPU estimate (in units, calibrated to docker-compose cpus * 100):
//     *   Base 2 units, then additive penalties for structural complexity signals.
//     *   Capped at 80 so even the heaviest query fits on server-5 (400 units)
//     *   but exceeds the small servers (25 units for server-1/4).
//     *
//     * RAM estimate (in GB):
//     *   Calibrated to the actual container mem_limits (0.032 – 4.0 GB).
//     *   A heavy analytic query should require ~0.05-0.1 GB so it fits server-5
//     *   but stresses server-2 (0.032 GB) and server-3 (0.064 GB).
//     *
//     * Why not EXPLAIN?
//     *   EXPLAIN needs a DB connection before we know which DB to use (chicken-and-egg).
//     *   EXPLAIN ANALYZE actually executes the query — doubles the work.
//     *   This structural parse is free and fast, runs in microseconds per query.
//     */
//    private void estimateQueryResources(Query query) {
//        String sql = query.getSql().toUpperCase().trim();
//
//        // ── Count structural signals ──────────────────────────────────────────
//        int joinCount      = countMatches(JOIN_PATTERN, sql);
//        // Subtract 1 from SELECT count: every query has at least one SELECT
//        int subqueryDepth  = Math.max(0, countMatches(SUBQUERY_PATTERN, sql) - 1);
//        int aggregateCount = countMatches(AGGREGATE_PATTERN, sql);
//        boolean hasSort    = SORT_PATTERN.matcher(sql).find();
//        boolean hasDistinct= DISTINCT_PATTERN.matcher(sql).find();
//        boolean hasLimit   = LIMIT_PATTERN.matcher(sql).find();
//        boolean hasWhere   = WHERE_PATTERN.matcher(sql).find();
//        boolean isWrite    = WRITE_PATTERN.matcher(sql).find();
//
//        // ── CPU estimate ──────────────────────────────────────────────────────
//        double cpu = 2.0;                          // base cost for any query
//        cpu += joinCount      * 8.0;               // each JOIN is expensive
//        cpu += subqueryDepth  * 6.0;               // nested SELECT adds planner work
//        cpu += aggregateCount * 4.0;               // GROUP BY / aggregates need sort+hash
//        cpu += hasSort    ? 5.0 : 0.0;             // ORDER BY requires a sort pass
//        cpu += hasDistinct? 4.0 : 0.0;             // DISTINCT deduplication
//        cpu += isWrite    ? 3.0 : 0.0;             // WAL write overhead
//        cpu -= hasWhere   ? 1.0 : 0.0;             // WHERE often reduces work via index
//        cpu -= hasLimit   ? 1.5 : 0.0;             // LIMIT allows early exit
//
//        cpu = Math.max(1.0, Math.min(cpu, 80.0));  // clamp [1, 80]
//
//        // ── RAM estimate (GB) ─────────────────────────────────────────────────
//        // Keep values small — server-2 only has 0.032 GB total!
//        double ram = 0.002;                         // base: any query needs a little RAM
//        ram += joinCount      * 0.008;              // hash tables for joins
//        ram += subqueryDepth  * 0.005;              // intermediate result materialisation
//        ram += aggregateCount * 0.004;              // hash aggregation buffers
//        ram += hasSort    ? 0.006 : 0.0;            // sort buffer
//        ram += hasDistinct? 0.004 : 0.0;            // dedup hash set
//        ram += !hasLimit  ? 0.003 : 0.0;            // no LIMIT → full result set in memory
//
//        ram = Math.max(0.001, Math.min(ram, 0.5)); // clamp [0.001, 0.5 GB]
//
//        // ── Complexity factor (0–1) ───────────────────────────────────────────
//        double complexity;
//        if (joinCount >= 3 || subqueryDepth >= 2) {
//            complexity = Math.min(0.8 + (joinCount - 2) * 0.05, 1.0);
//        } else if (joinCount == 2 || aggregateCount >= 2) {
//            complexity = 0.7;
//        } else if (joinCount == 1 || aggregateCount == 1 || hasSort) {
//            complexity = 0.5;
//        } else if (isWrite) {
//            complexity = 0.4;
//        } else {
//            complexity = 0.2; // plain SELECT, no frills
//        }
//
//        query.setEstimatedCPU(cpu);
//        query.setEstimatedMemory(ram);
//        query.setEstimatedCost(query.calculateEstimatedCost());
//        query.setComplexityFactor(complexity);
//
//        log.debug("Estimate → joins={} subqueries={} aggregates={} sort={} distinct={} " +
//                        "limit={} write={} | cpu={:.2f} ram={:.4f}GB complexity={:.2f}",
//                joinCount, subqueryDepth, aggregateCount, hasSort, hasDistinct,
//                hasLimit, isWrite, cpu, ram, complexity);
//    }
//
//    private int countMatches(Pattern pattern, String text) {
//        return (int) pattern.matcher(text).results().count();
//    }
//
//    // ── PHASE 2 & 3: FOLLOWERS' RESPONSE AND EQUILIBRIUM SELECTION ───────────
//
//    private DatabaseServer selectOptimalServer(Query query) {
//        List<ServerBid> bids = collectBids(query);
//
//        List<ServerBid> validBids = bids.stream()
//                .filter(ServerBid::isValid)
//                .collect(Collectors.toList());
//
//        if (validBids.isEmpty()) {
//            log.warn("No valid bids received, starting escalation");
//            return handleRejection(query, bids);
//        }
//
//        return selectBestBid(validBids, query);
//    }
//
//    private List<ServerBid> collectBids(Query query) {
//        return servers.stream()
//                .filter(DatabaseServer::isActive)
//                .map(server -> {
//                    ServerBid bid = server.calculateBid(query);
//                    log.debug("  {} | bid={:.3f} | util={:.1f}% | cpu_avail={:.1f} | ram_avail={:.4f}GB",
//                            bid.getServerName(), bid.getBid(),
//                            server.getCurrentCapacityUtilization() * 100,
//                            server.getAvailableCpu(),
//                            server.getAvailableRam());
//                    return bid;
//                })
//                .collect(Collectors.toList());
//    }
//
//    private DatabaseServer handleRejection(Query query, List<ServerBid> originalBids) {
//        double currentReward = query.getOfferedReward();
//
//        for (int iteration = 1; iteration <= MAX_ESCALATION_ITERATIONS; iteration++) {
//            currentReward *= REWARD_ESCALATION_FACTOR;
//            query.setOfferedReward(currentReward);
//
//            log.info("Escalation iteration {}: New reward = {:.3f}", iteration, currentReward);
//
//            List<ServerBid> newBids = collectBids(query);
//            List<ServerBid> validBids = newBids.stream()
//                    .filter(ServerBid::isValid)
//                    .collect(Collectors.toList());
//
//            if (!validBids.isEmpty()) {
//                log.info("Escalation successful at iteration {}", iteration);
//                return selectBestBid(validBids, query);
//            }
//        }
//
//        // Last resort: least loaded server, forced
//        log.warn("Forced assignment after {} escalation iterations", MAX_ESCALATION_ITERATIONS);
//        DatabaseServer leastLoaded = servers.stream()
//                .filter(DatabaseServer::isActive)
//                .min(Comparator.comparingDouble(DatabaseServer::getCurrentCapacityUtilization))
//                .orElse(null);
//
//        if (leastLoaded != null) {
//            query.setStatus(Query.QueryStatus.QUEUED);
//            query.setErrorMessage("Forced assignment — query may be slow");
//        } else {
//            query.setStatus(Query.QueryStatus.REJECTED);
//        }
//
//        return leastLoaded;
//    }
//
//    private DatabaseServer selectBestBid(List<ServerBid> validBids, Query query) {
//        double averageLoad = servers.stream()
//                .filter(DatabaseServer::isActive)
//                .mapToDouble(DatabaseServer::getCurrentCapacityUtilization)
//                .average()
//                .orElse(0.5);
//
//        ServerBid bestBid = validBids.stream()
//                .max(Comparator.comparingDouble(bid -> {
//                    DatabaseServer server = getServerByName(bid.getServerName());
//                    if (server == null) return Double.NEGATIVE_INFINITY;
//
//                    double balancePenalty = Math.abs(
//                            server.getCurrentCapacityUtilization() - averageLoad);
//                    double jitter        = (Math.random() - 0.5) * 0.01;
//                    double socialWelfare = bid.getBid() - (GAMMA * balancePenalty) + jitter;
//
//                    log.info("  {} | welfare={:.3f} | bid={:.3f} | penalty={:.3f} | util={:.1f}%",
//                            server.getName(), socialWelfare, bid.getBid(),
//                            balancePenalty, server.getCurrentCapacityUtilization() * 100);
//
//                    return socialWelfare;
//                }))
//                .orElse(null);
//
//        if (bestBid == null) return null;
//
//        DatabaseServer selected = getServerByName(bestBid.getServerName());
//        log.info("✅ Selected: {} | bid={:.3f}", selected.getName(), bestBid.getBid());
//        return selected;
//    }
//
//    // ── Diagnostic (not on hot path) ─────────────────────────────────────────
//
//    public void verifyEquilibrium(Query query, DatabaseServer selectedServer) {
//        List<ServerBid> allBids = collectBids(query);
//
//        ServerBid selectedBid = allBids.stream()
//                .filter(bid -> bid.getServerName().equals(selectedServer.getName()))
//                .findFirst()
//                .orElse(null);
//
//        if (selectedBid == null) {
//            log.warn("Equilibrium verification failed — selected server bid not found");
//            return;
//        }
//
//        boolean equilibrium = allBids.stream()
//                .allMatch(bid -> bid.getBid() <= selectedBid.getBid());
//
//        if (equilibrium) {
//            log.info("✅ Nash Equilibrium verified for query {}", query.getQueryId());
//        } else {
//            log.warn("⚠️ Equilibrium not perfect — other servers had higher bids");
//        }
//    }
//
//    // ── Helpers ───────────────────────────────────────────────────────────────
//
//    private DatabaseServer getServerByName(String name) {
//        return servers.stream()
//                .filter(s -> s.getName().equals(name))
//                .findFirst()
//                .orElse(null);
//    }
//}