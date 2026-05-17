package com.dissertation.loadbalancer.stratergy;

import com.dissertation.loadbalancer.model.DatabaseServer;
import com.dissertation.loadbalancer.model.Query;

public interface LoadBalancerStratergy {
    DatabaseServer selectServer(Query query);
    String getStrategyName();
}