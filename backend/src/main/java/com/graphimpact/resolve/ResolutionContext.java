package com.graphimpact.resolve;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Inputs for one resolution run.
 *
 * @param snapshotRoot      directory containing the materialised source tree of the target commit
 * @param sourceRoots       source roots (relative to snapshotRoot) used by the symbol solver
 * @param isProjectClass    predicate telling whether a fully qualified class belongs to the analysed project
 * @param projectMethodNames simple names of all project methods (used to classify unresolved calls)
 */
public record ResolutionContext(Path snapshotRoot, List<String> sourceRoots, Predicate<String> isProjectClass,
                                Set<String> projectMethodNames) {
}
