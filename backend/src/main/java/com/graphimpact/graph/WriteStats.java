package com.graphimpact.graph;

import org.neo4j.driver.summary.SummaryCounters;

/** Accumulates Neo4j write counters across several statements. */
public class WriteStats {
    private long nodesCreated;
    private long nodesDeleted;
    private long relationshipsCreated;
    private long relationshipsDeleted;
    private long propertiesSet;

    public void add(SummaryCounters c) {
        nodesCreated += c.nodesCreated();
        nodesDeleted += c.nodesDeleted();
        relationshipsCreated += c.relationshipsCreated();
        relationshipsDeleted += c.relationshipsDeleted();
        propertiesSet += c.propertiesSet();
    }

    public void add(WriteStats o) {
        nodesCreated += o.nodesCreated;
        nodesDeleted += o.nodesDeleted;
        relationshipsCreated += o.relationshipsCreated;
        relationshipsDeleted += o.relationshipsDeleted;
        propertiesSet += o.propertiesSet;
    }

    public long getNodesCreated() { return nodesCreated; }
    public long getNodesDeleted() { return nodesDeleted; }
    public long getRelationshipsCreated() { return relationshipsCreated; }
    public long getRelationshipsDeleted() { return relationshipsDeleted; }
    public long getPropertiesSet() { return propertiesSet; }

    public long totalChanges() {
        return nodesCreated + nodesDeleted + relationshipsCreated + relationshipsDeleted;
    }
}
