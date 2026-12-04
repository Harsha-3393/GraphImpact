package com.graphimpact.graph;

/**
 * AUTO: incremental when an index exists and the change is not too large, otherwise full.
 * INCREMENTAL: incremental if an index exists (a first index is always full).
 * FULL: wipe and rebuild the namespace.
 */
public enum UpdateMode { AUTO, INCREMENTAL, FULL }
