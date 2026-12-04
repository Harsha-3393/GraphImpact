package com.graphimpact.model;

/**
 * A method-level change between two commits.
 * changeType: ADDED, MODIFIED, DELETED, or FIELD_DEPENDENCY (method text unchanged, but it reads/writes a field,
 * constant or initializer of its class that changed).
 *
 * @param testMethod true for test code (test methods and helpers in test files/classes)
 * @param relatedId for an ADDED/DELETED pair in the same class with the same name: the counterpart (likely a
 *                  signature change)
 */
public record MethodChange(String id, String label, String changeType, String classFqn, String filePath,
                           int startLine, int endLine, int complexity, boolean testMethod, String detail,
                           String relatedId) {
}
