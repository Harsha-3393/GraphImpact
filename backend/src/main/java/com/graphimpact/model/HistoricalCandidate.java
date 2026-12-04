package com.graphimpact.model;

/**
 * A method that historically changed together with a changed method but is NOT reachable through dependencies in
 * the analysed depth. This is logical (evolutionary) coupling, explicitly not a dependency.
 */
public record HistoricalCandidate(String id, String label, String coChangedWithId, long support, double confidence,
                                  boolean existsInCurrentGraph, boolean testMethod, String explanation) {
}
