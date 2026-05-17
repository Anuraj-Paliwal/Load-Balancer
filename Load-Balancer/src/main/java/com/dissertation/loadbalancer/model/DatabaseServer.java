package com.dissertation.loadbalancer.model;

import lombok.Data;
import javax.sql.DataSource;
import java.util.concurrent.atomic.AtomicInteger;

@Data
public class DatabaseServer {
    private String name;
    private String url;
    private DataSource dataSource;
    private boolean active;
    private AtomicInteger activeConnections;
    private long totalQueries;
    private long totalResponseTime;

    // Resource tracking
    private double totalRam;
    private double availableRam;
    private double totalCpu;
    private double availableCpu;

    // Economic tracking
    private double balance;
    private double totalResourcesConsumed;
    private int queriesProcessed;

    // Bidding parameters
    private double capacityThreshold = 0.75;
    private double rejectionThreshold = 0.92;

    public DatabaseServer() {
        this.activeConnections = new AtomicInteger(0);
        this.active = true;
        this.totalQueries = 0;
        this.totalResponseTime = 0;
        this.totalRam = 8.0;
        this.availableRam = 8.0;
        this.totalCpu = 100.0;
        this.availableCpu = 100.0;
        this.balance = 0.0;
        this.totalResourcesConsumed = 0.0;
        this.queriesProcessed = 0;
    }

    public void setAvailableRam(double availableRam) {
        this.availableRam = Math.max(0, Math.min(availableRam, totalRam));
    }

    public void setAvailableCpu(double availableCpu) {
        this.availableCpu = Math.max(0, Math.min(availableCpu, totalCpu));
    }

    /**
     * BUG FIX: These were previously getter-style methods that returned a value
     * but never updated the server's state. DockerStatistics was calling them
     * thinking it was setting values, so resource tracking was completely broken.
     * Renamed to updateAvailableRam/Cpu and now actually set the fields.
     */
    public void updateAvailableRam(double availableRamGB) {
        this.availableRam = Math.max(0, Math.min(availableRamGB, totalRam));
    }

    public void updateAvailableCpu(double availableCpuPercent) {
        this.availableCpu = Math.max(0, Math.min(availableCpuPercent, totalCpu));
    }

    public double getAverageResponseTime() {
        return totalQueries > 0 ? (double) totalResponseTime / totalQueries : 0.0;
    }

    public void recordQuery(long responseTimeMs) {
        totalQueries++;
        totalResponseTime += responseTimeMs;
    }

    public int getCurrentLoad() {
        return activeConnections.get();
    }

    public double getCurrentCapacityUtilization() {
        double cpuUtil = (totalCpu - availableCpu) / totalCpu;
        double ramUtil = (totalRam - availableRam) / totalRam;
        return Math.max(cpuUtil, ramUtil);
    }

    public boolean canHandleQuery(double requiredCpu, double requiredMemory) {
        return availableCpu >= requiredCpu && availableRam >= requiredMemory;
    }

    public ServerBid calculateBid(Query query) {
        double estimatedCost = query.calculateEstimatedCost();
        double offeredReward = query.getOfferedReward();

        if (!canHandleQuery(query.getEstimatedCPU(), query.getEstimatedMemory())) {
            return new ServerBid(this.name, Double.NEGATIVE_INFINITY, 0.0);
        }

        double expectedProfit = offeredReward - estimatedCost;

        double futureCapacity = getCurrentCapacityUtilization() +
                (estimatedCost / Math.max(totalCpu, totalRam));

        double bid;
        double acceptanceProbability;

        if (futureCapacity > rejectionThreshold) {
            bid = Double.NEGATIVE_INFINITY;
            acceptanceProbability = 0.0;
        } else if (futureCapacity > capacityThreshold) {
            double stress = (futureCapacity - capacityThreshold)
                    / (rejectionThreshold - capacityThreshold);
            bid = expectedProfit * (1.0 - stress);  // smooth degradation, not cliff
            acceptanceProbability = 1.0 - stress;
        } else {
            bid = expectedProfit;
            acceptanceProbability = 1.0;
        }

        return new ServerBid(this.name, bid, acceptanceProbability);
    }

    public synchronized boolean reserveResources(double cpu, double ram) {
        // Check INSIDE the synchronized block — this closes the TOCTOU race
        if (!canHandleQuery(cpu, ram)) {
            return false;
        }
        this.availableCpu = Math.max(0, this.availableCpu - cpu);
        this.availableRam = Math.max(0, this.availableRam - ram);
        this.queriesProcessed++;
        return true;
    }

    public synchronized void releaseResources(double cpu, double ram) {
        this.availableCpu = Math.min(totalCpu, this.availableCpu + cpu);
        this.availableRam = Math.min(totalRam, this.availableRam + ram);
    }

    public void recordProfit(double reward, double actualCost) {
        double profit = reward - actualCost;
        this.balance += profit;
        this.totalResourcesConsumed += actualCost;
    }

    @Data
    public static class ServerBid {
        private final String serverName;
        private final double bid;
        private final double acceptanceProbability;

        public ServerBid(String serverName, double bid, double acceptanceProbability) {
            this.serverName = serverName;
            this.bid = bid;
            this.acceptanceProbability = acceptanceProbability;
        }

        public boolean isValid() {
            return bid > Double.NEGATIVE_INFINITY && bid >= 0;
        }
    }
}