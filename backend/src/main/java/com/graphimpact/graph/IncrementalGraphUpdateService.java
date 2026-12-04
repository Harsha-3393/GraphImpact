package com.graphimpact.graph;

import com.github.javaparser.JavaParser;
import com.graphimpact.common.MethodIds;
import com.graphimpact.common.TypeNames;
import com.graphimpact.config.GraphImpactProperties;
import com.graphimpact.git.FileChange;
import com.graphimpact.git.GitAnalysisService;
import com.graphimpact.model.GraphUpdateReport;
import com.graphimpact.registry.RepositoryInfo;
import com.graphimpact.registry.RepositoryRegistryService;
import com.graphimpact.resolve.CallEdge;
import com.graphimpact.resolve.DependencyResolutionService;
import com.graphimpact.resolve.OverrideEdge;
import com.graphimpact.resolve.ResolutionContext;
import com.graphimpact.resolve.ResolvedFile;
import com.graphimpact.resolve.TypeRelation;
import com.graphimpact.resolve.UnresolvedCall;
import com.graphimpact.source.ParsedClass;
import com.graphimpact.source.ParsedFile;
import com.graphimpact.source.ParsedMethod;
import com.graphimpact.source.SourceAnalysisService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * Keeps the Neo4j dependency graph of a namespace consistent with a Git commit.
 *
 * <h2>Actual behaviour (documented honestly)</h2>
 * <ol>
 *   <li><b>First index / FULL mode</b>: full rebuild — all Java files of the commit are parsed and resolved.</li>
 *   <li><b>Incremental update</b> from the indexed commit C1 to C2:
 *     <ul>
 *       <li>JGit diff C1..C2 (with rename detection) yields added / modified / renamed / deleted Java files.</li>
 *       <li>The snapshot workspace is patched with only those files.</li>
 *       <li><i>Dependent files</i> are computed from the existing graph: files with CALLS/OVERRIDES into the changed
 *       files, files whose type references mention a class declared (before or after) in a changed file, and files
 *       with unresolved calls whose names now exist. Only their <i>outgoing</i> dependencies are re-resolved, because
 *       a change to a type can change how unchanged callers resolve (new overload, changed supertype, ...).</li>
 *       <li>Changed files are re-parsed and re-resolved; methods are classified as added / modified (body hash
 *       changed) / moved (only lines changed) / unchanged; only added, modified and moved methods are written.</li>
 *       <li>Stale methods, classes, files and obsolete edges are deleted; edges are synchronised by set difference
 *       so unchanged edges are not rewritten; unaffected parts of the graph are never touched.</li>
 *     </ul></li>
 *   <li><b>AUTO fallback</b>: a full rebuild is used when no snapshot exists or when more than
 *   {@code graphimpact.incremental.full-rebuild-threshold} of the files changed. The report states the reason.</li>
 * </ol>
 * Correctness of the incremental algorithm can be checked against a full rebuild with
 * {@link GraphConsistencyService}.
 */
@Service
public class IncrementalGraphUpdateService {
    private static final Logger log = LoggerFactory.getLogger(IncrementalGraphUpdateService.class);
    private static final List<String> STRUCTURAL_LABELS = List.of("Method", "Class", "File", "Package");

    private final GitAnalysisService git;
    private final SourceAnalysisService sourceAnalysis;
    private final DependencyResolutionService resolver;
    private final Neo4jGraphService graph;
    private final SnapshotWorkspace workspace;
    private final RepositoryRegistryService registry;
    private final GraphImpactProperties properties;
    private final Map<String, ReentrantLock> locks = new ConcurrentHashMap<>();

    public IncrementalGraphUpdateService(GitAnalysisService git, SourceAnalysisService sourceAnalysis,
                                         DependencyResolutionService resolver, Neo4jGraphService graph,
                                         SnapshotWorkspace workspace, RepositoryRegistryService registry,
                                         GraphImpactProperties properties) {
        this.git = git;
        this.sourceAnalysis = sourceAnalysis;
        this.resolver = resolver;
        this.graph = graph;
        this.workspace = workspace;
        this.registry = registry;
        this.properties = properties;
    }

    public record IndexState(String commit, List<String> sourceRoots) {
    }

    public IndexState indexState(String namespace) {
        List<Map<String, Object>> rows = graph.read(CypherQueries.GET_INDEX_STATE, Map.of("ns", namespace));
        if (rows.isEmpty() || rows.get(0).get("commit") == null) {
            return null;
        }
        return new IndexState((String) rows.get(0).get("commit"), Neo4jGraphService.strings(rows.get(0).get("sourceRoots")));
    }

    public List<Map<String, Object>> updateHistory(String namespace, int limit) {
        return graph.read(CypherQueries.LIST_GRAPH_UPDATES, Map.of("ns", namespace, "limit", limit)).stream()
                .map(r -> {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> u = (Map<String, Object>) r.get("u");
                    return u;
                }).toList();
    }

    /** Brings the main graph of a repository to {@code targetRevision}. */
    public GraphUpdateReport update(RepositoryInfo repo, String targetRevision, UpdateMode mode) {
        return update(repo, repo.namespace(), targetRevision, mode);
    }

    public GraphUpdateReport update(RepositoryInfo repo, String namespace, String targetRevision, UpdateMode mode) {
        ReentrantLock lock = locks.computeIfAbsent(namespace, k -> new ReentrantLock());
        lock.lock();
        try {
            return doUpdate(repo, namespace, targetRevision, mode);
        } finally {
            lock.unlock();
        }
    }

    private GraphUpdateReport doUpdate(RepositoryInfo repo, String ns, String targetRevision, UpdateMode mode) {
        long t0 = System.nanoTime();
        String target = git.resolveCommit(repo.path(), targetRevision);
        IndexState state = indexState(ns);
        GraphUpdateReport report = new GraphUpdateReport();
        report.namespace = ns;
        report.toCommit = target;
        report.fromCommit = state == null ? null : state.commit();
        report.requestedMode = mode.name();

        if (mode != UpdateMode.FULL && state != null && state.commit().equals(target) && workspace.exists(ns)) {
            report.effectiveMode = "NOOP";
            report.totalJavaFiles = (int) Neo4jGraphService.num(graph.read(CypherQueries.FILE_COUNT, Map.of("ns", ns)).get(0).get("n"));
            report.timingsMs.put("total", ms(t0));
            report.graphTotals = graph.namespaceCounts(ns);
            return report;
        }

        boolean full = mode == UpdateMode.FULL || state == null;
        if (state == null && mode != UpdateMode.FULL) {
            report.fallbackReason = "No existing index for this namespace: initial full build";
        }
        if (!full && !workspace.exists(ns)) {
            full = true;
            report.fallbackReason = "Snapshot workspace missing: full rebuild required";
        }
        List<FileChange> changes = List.of();
        if (!full) {
            long td = System.nanoTime();
            changes = git.diffJavaFiles(repo.path(), state.commit(), target);
            report.timingsMs.put("gitDiff", ms(td));
            long indexedFiles = Neo4jGraphService.num(graph.read(CypherQueries.FILE_COUNT, Map.of("ns", ns)).get(0).get("n"));
            if (mode == UpdateMode.AUTO && indexedFiles > 0
                    && changes.size() > properties.getIncremental().getFullRebuildThreshold() * indexedFiles) {
                full = true;
                report.fallbackReason = String.format("%d of %d files changed (> %.0f%% threshold): full rebuild is cheaper",
                        changes.size(), indexedFiles, properties.getIncremental().getFullRebuildThreshold() * 100);
            }
        }

        if (full) {
            fullRebuild(repo, ns, target, report);
        } else {
            incremental(repo, ns, state, target, changes, report);
        }
        report.timingsMs.put("total", ms(t0));
        report.graphTotals = graph.namespaceCounts(ns);
        graph.write(CypherQueries.RECORD_GRAPH_UPDATE, Map.of("ns", ns,
                "uid", ns + "::update::" + report.timestamp + "::" + System.nanoTime() + "::" + target.substring(0, 8), "props", report.toGraphProperties()));
        log.info("Graph {} updated to {} ({}): +{} ~{} -{} methods, +{} -{} calls in {} ms", ns, target.substring(0, 8),
                report.effectiveMode, report.methodsAdded, report.methodsModified, report.methodsRemoved,
                report.callsAdded, report.callsRemoved, report.timingsMs.get("total"));
        return report;
    }

    // ------------------------------------------------------------------------------------------ full rebuild

    private void fullRebuild(RepositoryInfo repo, String ns, String target, GraphUpdateReport report) {
        report.effectiveMode = "FULL";
        WriteStats stats = new WriteStats();
        long t = System.nanoTime();
        stats.add(registry.wipeNamespace(ns, STRUCTURAL_LABELS));
        report.timingsMs.put("wipe", ms(t));

        t = System.nanoTime();
        Map<String, String> files = git.readAllJavaFiles(repo.path(), target);
        workspace.reset(ns, files);
        Set<String> roots = SnapshotWorkspace.sourceRoots(files);
        report.timingsMs.put("snapshot", ms(t));
        report.totalJavaFiles = files.size();
        report.filesAdded = files.size();

        apply(ns, roots, files, Set.of(), Set.of(), report, stats, true);
        graph.write(CypherQueries.SET_INDEX_STATE, Map.of("ns", ns, "commit", target, "sourceRoots", new ArrayList<>(roots)));
        copyStats(stats, report);
    }

    // ------------------------------------------------------------------------------------------ incremental

    private void incremental(RepositoryInfo repo, String ns, IndexState state, String target,
                             List<FileChange> changes, GraphUpdateReport report) {
        report.effectiveMode = "INCREMENTAL";
        WriteStats stats = new WriteStats();
        Set<String> writtenPaths = new LinkedHashSet<>();
        Set<String> deletedPaths = new LinkedHashSet<>();
        for (FileChange c : changes) {
            switch (c.type()) {
                case ADDED, COPIED -> {
                    report.filesAdded++;
                    writtenPaths.add(c.newPath());
                }
                case MODIFIED -> {
                    report.filesModified++;
                    writtenPaths.add(c.newPath());
                }
                case RENAMED -> {
                    report.filesRenamed++;
                    writtenPaths.add(c.newPath());
                    deletedPaths.add(c.oldPath());
                }
                case DELETED -> {
                    report.filesDeleted++;
                    deletedPaths.add(c.oldPath());
                }
            }
        }
        long t = System.nanoTime();
        Map<String, String> contents = git.readFiles(repo.path(), target, new ArrayList<>(writtenPaths));
        workspace.apply(ns, contents, deletedPaths);
        Set<String> roots = new LinkedHashSet<>(state.sourceRoots());
        roots.addAll(SnapshotWorkspace.sourceRoots(contents));
        report.timingsMs.put("snapshot", ms(t));

        apply(ns, roots, contents, deletedPaths, Set.of(), report, stats, false);
        report.totalJavaFiles = (int) Neo4jGraphService.num(graph.read(CypherQueries.FILE_COUNT, Map.of("ns", ns)).get(0).get("n"));
        graph.write(CypherQueries.SET_INDEX_STATE, Map.of("ns", ns, "commit", target, "sourceRoots", new ArrayList<>(roots)));
        copyStats(stats, report);
    }

    // ------------------------------------------------------------------------------------------ core

    /**
     * Applies a set of written (added/modified/renamed-to) and deleted files to the graph.
     *
     * @param written path -> new content (already materialised in the snapshot)
     * @param full    true when the namespace was wiped (no dependents, nothing stale)
     */
    private void apply(String ns, Set<String> roots, Map<String, String> written, Set<String> deleted,
                       Set<String> extraDependents, GraphUpdateReport report, WriteStats stats, boolean full) {
        Set<String> touchedUids = new LinkedHashSet<>();
        written.keySet().forEach(p -> touchedUids.add(MethodIds.uid(ns, p)));
        deleted.forEach(p -> touchedUids.add(MethodIds.uid(ns, p)));

        // 1. cheap parse of the new versions (class / method names) to find dependents before mutating the graph
        long t = System.nanoTime();
        Map<String, ParsedFile> quick = new LinkedHashMap<>();
        if (!full) {
            written.forEach((p, c) -> quick.put(p, sourceAnalysis.parse(p, c)));
        }
        Set<String> dependents = new TreeSet<>(extraDependents);
        if (!full && !touchedUids.isEmpty()) {
            dependents.addAll(findDependents(ns, touchedUids, quick.values()));
            dependents.removeAll(written.keySet());
            dependents.removeAll(deleted);
        }
        report.dependentFiles = new ArrayList<>(dependents);
        report.dependentFilesReanalysed = dependents.size();
        report.timingsMs.put("dependents", ms(t));

        // 2. remember the previous state of every touched file, then delete removed files. Methods/classes of a
        //    deleted (or renamed-from) file that still exist in a written file are kept, so a rename/move preserves
        //    node identity and all incoming edges from unaffected code.
        t = System.nanoTime();
        Map<String, Map<String, Object>> existingBefore = new HashMap<>();
        Set<String> keepMethods = new HashSet<>();
        Set<String> keepClasses = new HashSet<>();
        if (!full) {
            graph.read(CypherQueries.EXISTING_METHODS_IN_FILES, Map.of("fileUids", new ArrayList<>(touchedUids)))
                    .forEach(r -> existingBefore.put((String) r.get("uid"), r));
            for (ParsedFile pf : quick.values()) {
                pf.methods().forEach(m -> keepMethods.add(MethodIds.uid(ns, m.id())));
                pf.classes().forEach(c -> keepClasses.add(MethodIds.uid(ns, c.fqn())));
            }
            report.methodsRemoved += (int) existingBefore.keySet().stream().filter(u -> !keepMethods.contains(u)).count();
        }
        if (!deleted.isEmpty()) {
            List<String> uids = deleted.stream().map(p -> MethodIds.uid(ns, p)).toList();
            stats.add(graph.write(CypherQueries.DELETE_STALE_METHODS, Map.of("fileUids", uids, "keep", new ArrayList<>(keepMethods))));
            stats.add(graph.write(CypherQueries.DELETE_STALE_CLASSES, Map.of("fileUids", uids, "keep", new ArrayList<>(keepClasses))));
            stats.add(graph.write(CypherQueries.DELETE_FILES, Map.of("fileUids", uids)));
        }

        // 3. project knowledge for the resolver
        Set<String> projectClasses = new HashSet<>();
        Set<String> projectMethodNames = new HashSet<>();
        if (!full) {
            List<String> writtenUids = written.keySet().stream().map(p -> MethodIds.uid(ns, p)).toList();
            Set<String> oldClassesInWritten = new HashSet<>();
            graph.read(CypherQueries.CLASSES_IN_FILES, Map.of("fileUids", writtenUids)).forEach(r -> oldClassesInWritten.add((String) r.get("fqn")));
            for (Map<String, Object> r : graph.read(CypherQueries.CLASS_FQNS, Map.of("ns", ns))) {
                if (!oldClassesInWritten.contains((String) r.get("fqn"))) {
                    projectClasses.add((String) r.get("fqn"));
                    projectMethodNames.add("new:" + r.get("simpleName"));
                }
            }
            graph.read(CypherQueries.METHOD_NAMES_OUTSIDE_FILES, Map.of("ns", ns, "fileUids", new ArrayList<>(touchedUids)))
                    .forEach(r -> projectMethodNames.add((String) r.get("name")));
            quick.values().forEach(pf -> addKnowledge(pf, projectClasses, projectMethodNames));
        } else {
            written.forEach((p, c) -> addKnowledge(sourceAnalysis.parse(p, c), projectClasses, projectMethodNames));
        }
        report.timingsMs.put("deleteAndKnowledge", ms(t));

        // 4. resolve written files and dependents with the symbol solver
        t = System.nanoTime();
        ResolutionContext ctx = new ResolutionContext(workspace.root(ns), new ArrayList<>(roots), projectClasses::contains, projectMethodNames);
        JavaParser parser = resolver.newResolvingParser(ctx);
        Map<String, ResolvedFile> resolvedWritten = new LinkedHashMap<>();
        for (String p : written.keySet()) {
            resolvedWritten.put(p, resolver.resolveFile(parser, ctx, p));
        }
        Map<String, ResolvedFile> resolvedDependents = new LinkedHashMap<>();
        for (String p : dependents) {
            if (workspace.root(ns).resolve(p).toFile().isFile()) {
                resolvedDependents.put(p, resolver.resolveFile(parser, ctx, p));
            }
        }
        report.filesReanalysed = resolvedWritten.size();
        report.timingsMs.put("resolve", ms(t));

        // 5. structural nodes of written files
        t = System.nanoTime();
        writeStructure(ns, resolvedWritten, existingBefore, report, stats, full);

        // 6. dependencies (edges) of written + dependent files, synchronised by set difference
        Map<String, ResolvedFile> all = new LinkedHashMap<>(resolvedWritten);
        all.putAll(resolvedDependents);
        syncEdges(ns, all, report, stats, full);
        writeUnresolved(ns, all, report, stats);
        stats.add(graph.write(CypherQueries.DELETE_EMPTY_PACKAGES, Map.of("ns", ns)));
        report.timingsMs.put("write", ms(t));
        for (ResolvedFile rf : all.values()) {
            rf.parsed().problems().stream().limit(3).forEach(pr -> report.parseProblems.add(rf.parsed().path() + ": " + firstLine(pr)));
            report.unresolvedSupertypes.addAll(rf.unresolvedSupertypes());
            report.externalCalls += rf.externalCalls();
        }
    }

    private static void addKnowledge(ParsedFile pf, Set<String> classes, Set<String> names) {
        for (ParsedClass c : pf.classes()) {
            classes.add(c.fqn());
            names.add("new:" + c.simpleName());
        }
        for (ParsedMethod m : pf.methods()) {
            names.add(m.name());
        }
    }

    private Set<String> findDependents(String ns, Set<String> touchedUids, Collection<ParsedFile> newVersions) {
        Set<String> out = new HashSet<>();
        List<String> uids = new ArrayList<>(touchedUids);
        graph.read(CypherQueries.FILES_DEPENDING_ON_FILES, Map.of("fileUids", uids)).forEach(r -> out.add((String) r.get("path")));

        Set<String> typeNames = new HashSet<>();
        Set<String> newNames = new HashSet<>();
        graph.read(CypherQueries.CLASSES_IN_FILES, Map.of("fileUids", uids)).forEach(r -> {
            typeNames.add((String) r.get("simpleName"));
            newNames.add("new " + r.get("simpleName"));
        });
        // names that disappear can change the "project candidate" classification of unresolved calls elsewhere
        graph.read(CypherQueries.METHOD_NAMES_IN_FILES, Map.of("fileUids", uids)).forEach(r -> newNames.add((String) r.get("name")));
        for (ParsedFile pf : newVersions) {
            pf.classes().forEach(c -> {
                typeNames.add(c.simpleName());
                newNames.add("new " + c.simpleName());
            });
            pf.methods().forEach(m -> newNames.add(m.constructor() ? "new " + TypeNames.simpleClassName(m.classFqn()) : m.name()));
        }
        if (!typeNames.isEmpty()) {
            graph.read(CypherQueries.FILES_REFERENCING_TYPES, Map.of("ns", ns, "typeNames", new ArrayList<>(typeNames)))
                    .forEach(r -> out.add((String) r.get("path")));
        }
        if (!newNames.isEmpty()) {
            graph.read(CypherQueries.FILES_WITH_UNRESOLVED_NAMES, Map.of("ns", ns, "names", new ArrayList<>(newNames)))
                    .forEach(r -> out.add((String) r.get("path")));
        }
        return out;
    }

    private void writeStructure(String ns, Map<String, ResolvedFile> files, Map<String, Map<String, Object>> existing,
                                GraphUpdateReport report, WriteStats stats, boolean full) {
        if (files.isEmpty()) {
            return;
        }
        List<String> fileUids = files.keySet().stream().map(p -> MethodIds.uid(ns, p)).toList();
        List<Map<String, Object>> fileRows = new ArrayList<>();
        List<Map<String, Object>> classRows = new ArrayList<>();
        List<Map<String, Object>> methodRows = new ArrayList<>();
        Set<String> keepClasses = new HashSet<>();
        Set<String> keepMethods = new HashSet<>();
        List<String> methodFilePairs = new ArrayList<>();
        List<String> fileClassPairs = new ArrayList<>();
        Set<String> seenMethods = new HashSet<>();

        for (ResolvedFile rf : files.values()) {
            ParsedFile pf = rf.parsed();
            String fileUid = MethodIds.uid(ns, pf.path());
            Map<String, Object> fp = new LinkedHashMap<>();
            fp.put("path", pf.path());
            fp.put("packageName", pf.packageName());
            fp.put("isTest", pf.testFile());
            fp.put("contentHash", pf.contentHash());
            fp.put("referencedTypes", new ArrayList<>(pf.referencedTypes()));
            fp.put("parseProblems", pf.problems().size());
            fileRows.add(Map.of("uid", fileUid, "props", fp));

            for (ParsedClass c : pf.classes()) {
                String classUid = MethodIds.uid(ns, c.fqn());
                keepClasses.add(classUid);
                fileClassPairs.add(fileUid + "|" + classUid);
                Map<String, Object> cp = new LinkedHashMap<>();
                cp.put("fqn", c.fqn());
                cp.put("simpleName", c.simpleName());
                cp.put("packageName", c.packageName());
                cp.put("kind", c.kind());
                cp.put("startLine", c.startLine());
                cp.put("endLine", c.endLine());
                cp.put("isEntryPoint", c.entryPoint());
                cp.put("annotations", c.annotations());
                cp.put("inTestCode", pf.testFile());
                cp.put("filePath", pf.path());
                classRows.add(Map.of("uid", classUid, "props", cp, "fileUid", fileUid,
                        "packageUid", MethodIds.uid(ns, "pkg:" + c.packageName())));
            }
            for (ParsedMethod m : pf.methods()) {
                String uid = MethodIds.uid(ns, m.id());
                if (!seenMethods.add(uid)) {
                    continue; // duplicate declaration (does not compile) - keep first
                }
                keepMethods.add(uid);
                methodFilePairs.add(uid + "|" + fileUid);
                Map<String, Object> old = existing.get(uid);
                if (old == null) {
                    report.methodsAdded++;
                } else if (!Objects.equals(old.get("bodyHash"), m.bodyHash()) || !Objects.equals(old.get("isTest"), m.testMethod())
                        || !Objects.equals(old.get("isEntryPoint"), m.entryPoint())) {
                    report.methodsModified++;
                } else if (!Objects.equals(old.get("fileUid"), fileUid)
                        || Neo4jGraphService.num(old.get("startLine")) != m.startLine()
                        || Neo4jGraphService.num(old.get("endLine")) != m.endLine()) {
                    report.methodsMoved++;
                } else {
                    report.methodsUnchangedInReanalysedFiles++;
                    continue;
                }
                methodRows.add(Map.of("uid", uid, "classUid", MethodIds.uid(ns, m.classFqn()), "fileUid", fileUid,
                        "props", methodProps(m, pf)));
            }
        }
        if (!full) {
            Map<String, Object> p = new HashMap<>();
            p.put("fileUids", fileUids);
            p.put("keep", new ArrayList<>(keepMethods));
            stats.add(graph.write(CypherQueries.DELETE_STALE_METHODS, p));
            p.put("keep", new ArrayList<>(keepClasses));
            stats.add(graph.write(CypherQueries.DELETE_STALE_CLASSES, p));
            stats.add(graph.write(CypherQueries.DELETE_STALE_DECLARED_IN, Map.of("fileUids", fileUids, "keepPairs", methodFilePairs)));
            stats.add(graph.write(CypherQueries.DELETE_STALE_FILE_CONTAINS, Map.of("fileUids", fileUids, "keepPairs", fileClassPairs)));
        }
        Map<String, Object> nsParam = Map.of("ns", ns);
        graph.writeBatched(CypherQueries.UPSERT_FILES, fileRows, nsParam, stats);
        graph.writeBatched(CypherQueries.UPSERT_CLASSES, classRows, nsParam, stats);
        graph.writeBatched(CypherQueries.UPSERT_METHODS, methodRows, nsParam, stats);
    }

    private static Map<String, Object> methodProps(ParsedMethod m, ParsedFile pf) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("id", m.id());
        p.put("name", m.name());
        p.put("classFqn", m.classFqn());
        p.put("classSimpleName", TypeNames.simpleClassName(m.classFqn()));
        p.put("packageName", pf.packageName());
        p.put("signature", m.displaySignature());
        p.put("params", m.paramTypes());
        p.put("startLine", m.startLine());
        p.put("endLine", m.endLine());
        p.put("loc", m.loc());
        p.put("complexity", m.complexity());
        p.put("bodyHash", m.bodyHash());
        p.put("isTest", m.testMethod());
        p.put("inTestCode", pf.testFile());
        p.put("isEntryPoint", m.entryPoint());
        p.put("isConstructor", m.constructor());
        p.put("isAbstract", m.isAbstract());
        p.put("isStatic", m.isStatic());
        p.put("visibility", m.visibility());
        p.put("filePath", pf.path());
        return p;
    }

    private void syncEdges(String ns, Map<String, ResolvedFile> files, GraphUpdateReport report, WriteStats stats, boolean full) {
        List<String> fileUids = files.keySet().stream().map(p -> MethodIds.uid(ns, p)).toList();

        // ---- CALLS: aggregate call sites per (from, to)
        Map<String, Map<String, Object>> desired = new LinkedHashMap<>();
        Map<String, TreeSet<String>> kinds = new HashMap<>();
        Map<String, TreeSet<Long>> lines = new HashMap<>();
        Map<String, Integer> counts = new HashMap<>();
        for (ResolvedFile rf : files.values()) {
            for (CallEdge e : rf.calls()) {
                String from = MethodIds.uid(ns, e.fromId());
                String to = MethodIds.uid(ns, e.toId());
                String key = from + "->" + to;
                kinds.computeIfAbsent(key, k -> new TreeSet<>()).add(e.kind());
                lines.computeIfAbsent(key, k -> new TreeSet<>()).add((long) e.line());
                counts.merge(key, 1, Integer::sum);
                desired.putIfAbsent(key, new HashMap<>(Map.of("from", from, "to", to)));
            }
        }
        desired.forEach((k, row) -> {
            row.put("kinds", new ArrayList<>(kinds.get(k)));
            row.put("lines", new ArrayList<>(lines.get(k)));
            row.put("count", counts.get(k));
        });
        Map<String, Map<String, Object>> existing = new HashMap<>();
        if (!full) {
            graph.read(CypherQueries.EXISTING_CALLS_FROM_FILES, Map.of("fileUids", fileUids))
                    .forEach(r -> existing.put(r.get("from") + "->" + r.get("to"), r));
        }
        List<Map<String, Object>> toDelete = new ArrayList<>();
        existing.forEach((k, r) -> {
            if (!desired.containsKey(k)) {
                toDelete.add(Map.of("from", r.get("from"), "to", r.get("to")));
            }
        });
        List<Map<String, Object>> toWrite = new ArrayList<>();
        int updated = 0;
        for (Map.Entry<String, Map<String, Object>> e : desired.entrySet()) {
            Map<String, Object> old = existing.get(e.getKey());
            if (old == null) {
                toWrite.add(e.getValue());
            } else if (!Objects.equals(old.get("kinds"), e.getValue().get("kinds")) || !Objects.equals(old.get("lines"), e.getValue().get("lines"))) {
                toWrite.add(e.getValue());
                updated++;
            }
        }
        graph.writeBatched(CypherQueries.DELETE_CALLS, toDelete, Map.of(), stats);
        long written = graph.writeBatched(CypherQueries.MERGE_CALLS, toWrite, Map.of(), stats);
        report.callsRemoved += toDelete.size();
        report.callsUpdated += updated;
        report.callsAdded += (int) Math.max(0, written - updated);
        report.callsToUnknownTargets += (int) Math.max(0, toWrite.size() - written);

        // ---- OVERRIDES
        Set<String> desiredOv = new LinkedHashSet<>();
        for (ResolvedFile rf : files.values()) {
            for (OverrideEdge o : rf.overrides()) {
                desiredOv.add(MethodIds.uid(ns, o.methodId()) + "->" + MethodIds.uid(ns, o.overriddenId()));
            }
        }
        Set<String> existingOv = new HashSet<>();
        if (!full) {
            graph.read(CypherQueries.EXISTING_OVERRIDES_FROM_FILES, Map.of("fileUids", fileUids))
                    .forEach(r -> existingOv.add(r.get("from") + "->" + r.get("to")));
        }
        report.overridesAdded += (int) graph.writeBatched(CypherQueries.MERGE_OVERRIDES, pairs(minus(desiredOv, existingOv)), Map.of(), stats);
        List<Map<String, Object>> ovDel = pairs(minus(existingOv, desiredOv));
        graph.writeBatched(CypherQueries.DELETE_OVERRIDES, ovDel, Map.of(), stats);
        report.overridesRemoved += ovDel.size();

        // ---- EXTENDS / IMPLEMENTS
        Set<String> desiredRel = new LinkedHashSet<>();
        for (ResolvedFile rf : files.values()) {
            for (TypeRelation r : rf.typeRelations()) {
                desiredRel.add(MethodIds.uid(ns, r.fromClass()) + "->" + MethodIds.uid(ns, r.toClass()) + "#" + r.kind());
            }
        }
        Set<String> existingRel = new HashSet<>();
        if (!full) {
            graph.read(CypherQueries.EXISTING_TYPE_RELS_FROM_FILES, Map.of("fileUids", fileUids))
                    .forEach(r -> existingRel.add(r.get("from") + "->" + r.get("to") + "#" + r.get("kind")));
        }
        List<Map<String, Object>> addExt = new ArrayList<>();
        List<Map<String, Object>> addImpl = new ArrayList<>();
        for (String k : minus(desiredRel, existingRel)) {
            Map<String, Object> row = relRow(k);
            ("EXTENDS".equals(row.get("kind")) ? addExt : addImpl).add(row);
        }
        report.typeRelationsAdded += (int) graph.writeBatched(CypherQueries.MERGE_EXTENDS, addExt, Map.of(), stats);
        report.typeRelationsAdded += (int) graph.writeBatched(CypherQueries.MERGE_IMPLEMENTS, addImpl, Map.of(), stats);
        List<Map<String, Object>> relDel = minus(existingRel, desiredRel).stream().map(IncrementalGraphUpdateService::relRow).toList();
        graph.writeBatched(CypherQueries.DELETE_TYPE_RELS, relDel, Map.of(), stats);
        report.typeRelationsRemoved += relDel.size();
    }

    private void writeUnresolved(String ns, Map<String, ResolvedFile> files, GraphUpdateReport report, WriteStats stats) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (ResolvedFile rf : files.values()) {
            Map<String, List<UnresolvedCall>> byMethod = new HashMap<>();
            rf.unresolved().forEach(u -> byMethod.computeIfAbsent(u.fromId(), k -> new ArrayList<>()).add(u));
            for (ParsedMethod m : rf.parsed().methods()) {
                List<UnresolvedCall> list = byMethod.getOrDefault(m.id(), List.of());
                report.unresolvedCalls += list.size();
                int candidates = (int) list.stream().filter(UnresolvedCall::projectCandidate).count();
                report.unresolvedProjectCandidates += candidates;
                List<String> encoded = list.stream().limit(50).map(UnresolvedCall::encode).toList();
                List<String> names = list.stream().map(UnresolvedCall::calleeName).distinct().limit(50).toList();
                rows.add(Map.of("uid", MethodIds.uid(ns, m.id()), "calls", encoded, "names", names, "candidates", candidates));
            }
        }
        graph.writeBatched(CypherQueries.SET_UNRESOLVED, rows, Map.of(), stats);
    }

    private static Set<String> minus(Set<String> a, Set<String> b) {
        Set<String> out = new LinkedHashSet<>(a);
        out.removeAll(b);
        return out;
    }

    private static List<Map<String, Object>> pairs(Collection<String> keys) {
        return keys.stream().map(k -> {
            int i = k.indexOf("->");
            return Map.<String, Object>of("from", k.substring(0, i), "to", k.substring(i + 2));
        }).toList();
    }

    private static Map<String, Object> relRow(String key) {
        int i = key.indexOf("->");
        int h = key.lastIndexOf('#');
        return Map.of("from", key.substring(0, i), "to", key.substring(i + 2, h), "kind", key.substring(h + 1));
    }

    private static void copyStats(WriteStats s, GraphUpdateReport r) {
        r.nodesCreated = s.getNodesCreated();
        r.nodesDeleted = s.getNodesDeleted();
        r.relationshipsCreated = s.getRelationshipsCreated();
        r.relationshipsDeleted = s.getRelationshipsDeleted();
        r.propertiesSet = s.getPropertiesSet();
    }

    private static String firstLine(String s) {
        int i = s.indexOf('\n');
        return i < 0 ? s : s.substring(0, i);
    }

    static long ms(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }

    /** Utility for callers that need timing of arbitrary code. */
    public static <T> T timed(Map<String, Long> timings, String key, Supplier<T> s) {
        long t = System.nanoTime();
        T v = s.get();
        timings.put(key, ms(t));
        return v;
    }

}
