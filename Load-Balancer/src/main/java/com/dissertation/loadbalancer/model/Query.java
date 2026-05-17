package com.dissertation.loadbalancer.model;

import lombok.Data;
import java.time.LocalDateTime;

@Data
public class Query {
    private String queryId;
    private String sql;
    private QueryType queryType;
    private double estimatedCost;
    private double estimatedCPU;        // Estimated CPU requirement
    private double estimatedMemory;     // Estimated memory requirement
    private double complexityFactor;    // Query complexity (0-1)
    private double offeredReward;       // Leader's offered reward
    private LocalDateTime arrivalTime;
    private LocalDateTime completionTime;
    private String selectedServer;
    private QueryStatus status;
    private String errorMessage;

    // Weight parameters for cost calculation
    private static final double ALPHA = 0.6;  // CPU weight
    private static final double BETA = 0.4;   // Memory weight

    // Automatically detect query type from SQL
    public QueryType detectQueryType() {
        if (sql == null) return QueryType.UNKNOWN;
        String upperSql = sql.trim().toUpperCase();
        if (upperSql.startsWith("SELECT")) {
            return QueryType.READ;
        } else if (upperSql.startsWith("INSERT") ||
                upperSql.startsWith("UPDATE") ||
                upperSql.startsWith("DELETE")) {
            return QueryType.WRITE;
        }
        return QueryType.UNKNOWN;
    }

    // Calculate estimated resource cost
    public double calculateEstimatedCost() {
        return ALPHA * estimatedCPU + BETA * estimatedMemory;
    }

    // Calculate base reward with profit margin
    public double calculateBaseReward() {
        double baseCost = calculateEstimatedCost();
        return baseCost * 1.2; // 20% profit margin
    }

    // Calculate final reward with complexity adjustment
    public double calculateFinalReward(double maxComplexity) {
        double baseReward = calculateBaseReward();
        double rewardMultiplier = 1.0;

        if (complexityFactor > 0.5) { // Complex queries
            rewardMultiplier = 1.0 + (complexityFactor / maxComplexity);
        }

        return baseReward * rewardMultiplier;
    }

    public enum QueryType {
        READ,
        WRITE,
        UNKNOWN
    }

    public enum QueryStatus {
        RECEIVED,
        COST_ESTIMATED,
        BIDDING,           // NEW: Waiting for server bids
        QUEUED,
        EXECUTING,
        COMPLETED,
        FAILED,
        REJECTED           // NEW: No server accepted
    }

    public long getExecutionTimeMs() {
        if (arrivalTime != null && completionTime != null) {
            return java.time.Duration.between(arrivalTime, completionTime).toMillis();
        }
        return 0;
    }
}