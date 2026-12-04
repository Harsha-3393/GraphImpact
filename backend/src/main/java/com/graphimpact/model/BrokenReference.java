package com.graphimpact.model;

import java.util.List;

/** A method that still contains unresolved calls named like a method deleted by the change. */
public record BrokenReference(String methodId, String label, String deletedMethodId, List<String> unresolvedCalls) {
}
