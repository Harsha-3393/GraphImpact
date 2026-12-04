package com.graphimpact.model;

import java.util.List;

/**
 * A method potentially affected by the change, with a complete explanation.
 *
 * @param level              number of dependency levels between the changed method and this method (1 = direct)
 * @param changedMethodId    the original changed method this explanation starts from (shortest path)
 * @param directDependencyId the method this one depends on directly (next step towards the change)
 * @param relationType       CALLS:<kinds> or DYNAMIC_DISPATCH
 * @param path               full dependency path, changed method first
 * @param reachedFromChanges all changed methods from which this method is reachable at the same minimal depth
 * @param shortestPathCount  number of distinct direct dependencies through which it was reached at minimal depth
 * @param priorityScore      heuristic ranking score in [0,1] (not a probability)
 */
public record ImpactedMethod(String id, String label, String classFqn, String packageName, String filePath,
                             int startLine, int level, String changedMethodId, String changedMethodChangeType,
                             String directDependencyId, String relationType, List<ImpactStep> path, String reason,
                             List<String> reachedFromChanges, int shortestPathCount, boolean entryPoint,
                             int fanIn, int complexity, long historicalChangeCount, long historicalBugFixCount,
                             boolean coveredByTests, double priorityScore) {
}
