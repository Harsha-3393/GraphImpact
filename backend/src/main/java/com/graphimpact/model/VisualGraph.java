package com.graphimpact.model;

import java.util.List;

public record VisualGraph(List<Node> nodes, List<Edge> edges, boolean truncated) {
    /** role: CHANGED, IMPACTED, TEST, ENTRY_POINT. */
    public record Node(String id, String label, String classFqn, String role, int level, String changeType) {
    }

    public record Edge(String source, String target, String relation) {
    }
}
