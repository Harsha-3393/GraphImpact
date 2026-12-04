package com.graphimpact.model;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Measured statistics of one graph update. All counts are produced by the update itself (Neo4j write counters and
 * GraphImpact's own bookkeeping); nothing is estimated.
 */
public class GraphUpdateReport {
    public String namespace;
    public String fromCommit;
    public String toCommit;
    public String requestedMode;
    /** FULL, INCREMENTAL or NOOP. */
    public String effectiveMode;
    public String fallbackReason;
    public int totalJavaFiles;
    public int filesAdded;
    public int filesModified;
    public int filesDeleted;
    public int filesRenamed;
    /** Changed files re-parsed and re-resolved. */
    public int filesReanalysed;
    /** Unchanged files whose outgoing dependencies were re-resolved because they depend on changed types. */
    public int dependentFilesReanalysed;
    public List<String> dependentFiles = new ArrayList<>();
    public int methodsAdded;
    public int methodsModified;
    public int methodsMoved;
    public int methodsRemoved;
    public int methodsUnchangedInReanalysedFiles;
    public int callsAdded;
    public int callsRemoved;
    public int callsUpdated;
    public int callsToUnknownTargets;
    public int overridesAdded;
    public int overridesRemoved;
    public int typeRelationsAdded;
    public int typeRelationsRemoved;
    public long nodesCreated;
    public long nodesDeleted;
    public long relationshipsCreated;
    public long relationshipsDeleted;
    public long propertiesSet;
    public int unresolvedCalls;
    public int unresolvedProjectCandidates;
    public int externalCalls;
    public List<String> parseProblems = new ArrayList<>();
    public List<String> unresolvedSupertypes = new ArrayList<>();
    public Map<String, Long> timingsMs = new LinkedHashMap<>();
    public Map<String, Long> graphTotals = new LinkedHashMap<>();
    public long timestamp = System.currentTimeMillis();

    public Map<String, Object> toGraphProperties() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("fromCommit", fromCommit == null ? "" : fromCommit);
        m.put("toCommit", toCommit);
        m.put("requestedMode", requestedMode);
        m.put("effectiveMode", effectiveMode);
        m.put("fallbackReason", fallbackReason == null ? "" : fallbackReason);
        m.put("filesAdded", filesAdded);
        m.put("filesModified", filesModified);
        m.put("filesDeleted", filesDeleted);
        m.put("filesRenamed", filesRenamed);
        m.put("filesReanalysed", filesReanalysed);
        m.put("dependentFilesReanalysed", dependentFilesReanalysed);
        m.put("methodsAdded", methodsAdded);
        m.put("methodsModified", methodsModified);
        m.put("methodsRemoved", methodsRemoved);
        m.put("callsAdded", callsAdded);
        m.put("callsRemoved", callsRemoved);
        m.put("nodesCreated", nodesCreated);
        m.put("nodesDeleted", nodesDeleted);
        m.put("relationshipsCreated", relationshipsCreated);
        m.put("relationshipsDeleted", relationshipsDeleted);
        m.put("durationMs", timingsMs.getOrDefault("total", 0L));
        m.put("timestamp", timestamp);
        return m;
    }
}
