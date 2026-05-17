package com.dissertation.loadbalancer.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;
import java.util.List;
import java.util.Map;

@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class QueryResult {
    private boolean success;
    private String message;           // Success or error message
    private String queryId;           // Reference to original query
    private String serverName;        // Which server executed it
    private long executionTimeMs;     // How long it took
    private int rowCount;             // Number of rows returned/affected
    private List<Map<String, Object>> data;  // Actual query results
    private Map<String, Double> serverBids;
    private double estimatedCost;
    private double offeredReward;
    private double complexityFactor;
    // For errors
    private String errorMessage;
    private String errorType;         // e.g., "SQL_SYNTAX_ERROR", "CONNECTION_TIMEOUT"
}