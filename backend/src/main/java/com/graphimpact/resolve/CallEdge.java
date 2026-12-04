package com.graphimpact.resolve;

/**
 * A resolved invocation from one project method to another.
 * kind: METHOD_CALL, STATIC_CALL, CONSTRUCTOR_CALL, SUPER_OR_THIS_CONSTRUCTOR, METHOD_REFERENCE, FIELD_INITIALIZER.
 */
public record CallEdge(String fromId, String toId, String kind, int line) {
}
