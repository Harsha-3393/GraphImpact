package com.graphimpact.resolve;

/** kind: EXTENDS or IMPLEMENTS, between fully qualified project class names. */
public record TypeRelation(String fromClass, String toClass, String kind) {
}
