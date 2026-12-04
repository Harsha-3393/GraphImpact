package com.graphimpact.model;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Element-wise comparison of an incrementally maintained graph with a from-scratch rebuild at the same commit. */
public class ConsistencyReport {
    public String commit;
    public boolean consistent;
    public long fullRebuildMs;
    /** element type -> [incremental count, full count, only in incremental, only in full]. */
    public Map<String, long[]> counts = new LinkedHashMap<>();
    public List<String> onlyInIncremental = new ArrayList<>();
    public List<String> onlyInFull = new ArrayList<>();
}
