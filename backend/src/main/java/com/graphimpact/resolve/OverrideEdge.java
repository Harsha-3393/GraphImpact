package com.graphimpact.resolve;

/** {@code methodId} overrides or implements {@code overriddenId} (declared in a project supertype). */
public record OverrideEdge(String methodId, String overriddenId) {
}
