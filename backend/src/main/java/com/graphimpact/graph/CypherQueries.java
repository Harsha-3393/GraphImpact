package com.graphimpact.graph;

import java.util.List;

/**
 * Every Cypher statement used by GraphImpact, in one place (also reproduced in docs/GRAPH_SCHEMA.md).
 * <p>
 * Every node carries {@code repoId} (the graph namespace) and a globally unique {@code uid} = namespace + "::" + localId,
 * protected by a uniqueness constraint, so MERGE never creates duplicates and several repositories (and evaluation
 * shadow graphs) can share one database.
 */
public final class CypherQueries {
    private CypherQueries() {
    }

    public static final List<String> SCHEMA = List.of(
            "CREATE CONSTRAINT repository_uid IF NOT EXISTS FOR (n:Repository) REQUIRE n.uid IS UNIQUE",
            "CREATE CONSTRAINT index_state_uid IF NOT EXISTS FOR (n:IndexState) REQUIRE n.uid IS UNIQUE",
            "CREATE CONSTRAINT file_uid IF NOT EXISTS FOR (n:File) REQUIRE n.uid IS UNIQUE",
            "CREATE CONSTRAINT package_uid IF NOT EXISTS FOR (n:Package) REQUIRE n.uid IS UNIQUE",
            "CREATE CONSTRAINT class_uid IF NOT EXISTS FOR (n:Class) REQUIRE n.uid IS UNIQUE",
            "CREATE CONSTRAINT method_uid IF NOT EXISTS FOR (n:Method) REQUIRE n.uid IS UNIQUE",
            "CREATE CONSTRAINT commit_uid IF NOT EXISTS FOR (n:Commit) REQUIRE n.uid IS UNIQUE",
            "CREATE CONSTRAINT hist_method_uid IF NOT EXISTS FOR (n:HistoricalMethod) REQUIRE n.uid IS UNIQUE",
            "CREATE CONSTRAINT graph_update_uid IF NOT EXISTS FOR (n:GraphUpdate) REQUIRE n.uid IS UNIQUE",
            "CREATE INDEX method_repo IF NOT EXISTS FOR (n:Method) ON (n.repoId)",
            "CREATE INDEX method_repo_name IF NOT EXISTS FOR (n:Method) ON (n.repoId, n.name)",
            "CREATE INDEX method_repo_class IF NOT EXISTS FOR (n:Method) ON (n.repoId, n.classFqn)",
            "CREATE INDEX class_repo IF NOT EXISTS FOR (n:Class) ON (n.repoId)",
            "CREATE INDEX file_repo IF NOT EXISTS FOR (n:File) ON (n.repoId)",
            "CREATE INDEX commit_repo IF NOT EXISTS FOR (n:Commit) ON (n.repoId)",
            "CREATE INDEX hist_repo IF NOT EXISTS FOR (n:HistoricalMethod) ON (n.repoId)");

    // ---------------------------------------------------------------- registry / state
    public static final String UPSERT_REPOSITORY = """
            MERGE (r:Repository {uid: $id})
            ON CREATE SET r.createdAt = timestamp()
            SET r.name = $name, r.path = $path, r.updatedAt = timestamp()""";
    public static final String FIND_REPOSITORY = "MATCH (r:Repository {uid: $id}) RETURN r.uid AS id, r.name AS name, r.path AS path, r.createdAt AS createdAt";
    public static final String LIST_REPOSITORIES = "MATCH (r:Repository) RETURN r.uid AS id, r.name AS name, r.path AS path, r.createdAt AS createdAt ORDER BY r.createdAt";
    public static final String DELETE_REPOSITORY = "MATCH (r:Repository {uid: $id}) DETACH DELETE r";
    public static final String GET_INDEX_STATE = "MATCH (s:IndexState {uid: $ns}) RETURN s.commit AS commit, s.sourceRoots AS sourceRoots, s.updatedAt AS updatedAt";
    public static final String SET_INDEX_STATE = """
            MERGE (s:IndexState {uid: $ns})
            SET s.repoId = $ns, s.commit = $commit, s.sourceRoots = $sourceRoots, s.updatedAt = timestamp()""";
    public static final String RECORD_GRAPH_UPDATE = """
            MATCH (s:IndexState {uid: $ns})
            CREATE (u:GraphUpdate {uid: $uid}) SET u += $props, u.repoId = $ns
            MERGE (s)-[:HAS_UPDATE]->(u)""";
    public static final String LIST_GRAPH_UPDATES = """
            MATCH (:IndexState {uid: $ns})-[:HAS_UPDATE]->(u:GraphUpdate)
            RETURN u {.*} AS u ORDER BY u.timestamp DESC LIMIT $limit""";

    // ---------------------------------------------------------------- structural graph
    /** Deletes one batch of a namespace's nodes of the given label; repeated until 0 rows. */
    public static String deleteBatch(String label) {
        return "MATCH (n:" + label + " {repoId: $ns}) WITH n LIMIT 5000 DETACH DELETE n RETURN count(*) AS deleted";
    }

    public static final String CLASS_FQNS = "MATCH (c:Class {repoId: $ns}) RETURN c.fqn AS fqn, c.simpleName AS simpleName";
    public static final String METHOD_NAMES_OUTSIDE_FILES = """
            MATCH (m:Method {repoId: $ns})-[:DECLARED_IN]->(f:File) WHERE NOT f.uid IN $fileUids
            RETURN DISTINCT m.name AS name""";
    public static final String FILE_COUNT = "MATCH (f:File {repoId: $ns}) RETURN count(f) AS n";
    public static final String CLASSES_IN_FILES = """
            MATCH (f:File)-[:CONTAINS]->(c:Class) WHERE f.uid IN $fileUids
            RETURN c.fqn AS fqn, c.simpleName AS simpleName""";
    public static final String METHOD_NAMES_IN_FILES = """
            MATCH (m:Method)-[:DECLARED_IN]->(f:File) WHERE f.uid IN $fileUids RETURN DISTINCT m.name AS name""";
    /** Files with at least one method calling (or overriding) a method declared in the given files. */
    public static final String FILES_DEPENDING_ON_FILES = """
            MATCH (target:Method)-[:DECLARED_IN]->(tf:File) WHERE tf.uid IN $fileUids
            MATCH (src:Method)-[:CALLS|OVERRIDES]->(target)
            MATCH (src)-[:DECLARED_IN]->(sf:File)
            WHERE NOT sf.uid IN $fileUids
            RETURN DISTINCT sf.path AS path""";
    /** Files whose textual type references mention any of the given simple class names. */
    public static final String FILES_REFERENCING_TYPES = """
            MATCH (f:File {repoId: $ns}) WHERE any(t IN f.referencedTypes WHERE t IN $typeNames)
            RETURN f.path AS path""";
    /** Files containing unresolved calls to any of the given names (they may now resolve). */
    public static final String FILES_WITH_UNRESOLVED_NAMES = """
            MATCH (m:Method {repoId: $ns}) WHERE any(u IN m.unresolvedNames WHERE u IN $names)
            MATCH (m)-[:DECLARED_IN]->(f:File) RETURN DISTINCT f.path AS path""";
    public static final String DELETE_METHODS_OF_FILES = """
            MATCH (m:Method)-[:DECLARED_IN]->(f:File) WHERE f.uid IN $fileUids DETACH DELETE m""";
    public static final String DELETE_CLASSES_OF_FILES = """
            MATCH (f:File)-[:CONTAINS]->(c:Class) WHERE f.uid IN $fileUids DETACH DELETE c""";
    public static final String DELETE_FILES = "MATCH (f:File) WHERE f.uid IN $fileUids DETACH DELETE f";
    public static final String DELETE_STALE_METHODS = """
            MATCH (m:Method)-[:DECLARED_IN]->(f:File) WHERE f.uid IN $fileUids AND NOT m.uid IN $keep
            DETACH DELETE m""";
    public static final String DELETE_STALE_CLASSES = """
            MATCH (f:File)-[:CONTAINS]->(c:Class) WHERE f.uid IN $fileUids AND NOT c.uid IN $keep
            DETACH DELETE c""";
    public static final String DELETE_STALE_DECLARED_IN = """
            MATCH (m:Method)-[r:DECLARED_IN]->(f:File) WHERE f.uid IN $fileUids AND NOT (m.uid + '|' + f.uid) IN $keepPairs
            DELETE r""";
    public static final String DELETE_STALE_FILE_CONTAINS = """
            MATCH (f:File)-[r:CONTAINS]->(c:Class) WHERE f.uid IN $fileUids AND NOT (f.uid + '|' + c.uid) IN $keepPairs
            DELETE r""";
    public static final String DELETE_EMPTY_PACKAGES = "MATCH (p:Package {repoId: $ns}) WHERE NOT (p)-[:CONTAINS]->() DETACH DELETE p";
    public static final String EXISTING_METHODS_IN_FILES = """
            MATCH (m:Method)-[:DECLARED_IN]->(f:File) WHERE f.uid IN $fileUids
            RETURN m.uid AS uid, m.bodyHash AS bodyHash, m.startLine AS startLine, m.endLine AS endLine,
                   m.isTest AS isTest, m.isEntryPoint AS isEntryPoint, f.uid AS fileUid""";
    public static final String UPSERT_FILES = """
            UNWIND $rows AS r
            MERGE (f:File {uid: r.uid})
            SET f += r.props, f.repoId = $ns""";
    public static final String UPSERT_CLASSES = """
            UNWIND $rows AS r
            MERGE (c:Class {uid: r.uid})
            SET c += r.props, c.repoId = $ns
            WITH c, r
            MERGE (p:Package {uid: r.packageUid})
            ON CREATE SET p.repoId = $ns, p.name = r.props.packageName
            MERGE (p)-[:CONTAINS]->(c)
            WITH c, r
            MATCH (f:File {uid: r.fileUid})
            MERGE (f)-[:CONTAINS]->(c)""";
    public static final String UPSERT_METHODS = """
            UNWIND $rows AS r
            MERGE (m:Method {uid: r.uid})
            SET m += r.props, m.repoId = $ns
            FOREACH (_ IN CASE WHEN r.props.isTest THEN [1] ELSE [] END | SET m:Test)
            FOREACH (_ IN CASE WHEN r.props.isTest THEN [] ELSE [1] END | REMOVE m:Test)
            WITH m, r
            MATCH (c:Class {uid: r.classUid})
            MERGE (c)-[:CONTAINS]->(m)
            WITH m, r
            MATCH (f:File {uid: r.fileUid})
            MERGE (m)-[:DECLARED_IN]->(f)""";
    public static final String SET_UNRESOLVED = """
            UNWIND $rows AS r
            MATCH (m:Method {uid: r.uid})
            SET m.unresolvedCalls = r.calls, m.unresolvedNames = r.names, m.unresolvedProjectCandidates = r.candidates""";

    // edges: existing outgoing edges of the methods/classes declared in a set of files
    public static final String EXISTING_CALLS_FROM_FILES = """
            MATCH (m:Method)-[:DECLARED_IN]->(f:File) WHERE f.uid IN $fileUids
            MATCH (m)-[r:CALLS]->(t:Method)
            RETURN m.uid AS from, t.uid AS to, r.kinds AS kinds, r.lines AS lines""";
    public static final String EXISTING_OVERRIDES_FROM_FILES = """
            MATCH (m:Method)-[:DECLARED_IN]->(f:File) WHERE f.uid IN $fileUids
            MATCH (m)-[r:OVERRIDES]->(t:Method)
            RETURN m.uid AS from, t.uid AS to""";
    public static final String EXISTING_TYPE_RELS_FROM_FILES = """
            MATCH (f:File)-[:CONTAINS]->(c:Class) WHERE f.uid IN $fileUids
            MATCH (c)-[r:EXTENDS|IMPLEMENTS]->(t:Class)
            RETURN c.uid AS from, t.uid AS to, type(r) AS kind""";
    public static final String DELETE_CALLS = """
            UNWIND $rows AS r MATCH (:Method {uid: r.from})-[x:CALLS]->(:Method {uid: r.to}) DELETE x""";
    public static final String MERGE_CALLS = """
            UNWIND $rows AS r
            MATCH (a:Method {uid: r.from}) MATCH (b:Method {uid: r.to})
            MERGE (a)-[x:CALLS]->(b)
            SET x.kinds = r.kinds, x.lines = r.lines, x.count = r.count
            RETURN count(x) AS written""";
    public static final String DELETE_OVERRIDES = """
            UNWIND $rows AS r MATCH (:Method {uid: r.from})-[x:OVERRIDES]->(:Method {uid: r.to}) DELETE x""";
    public static final String MERGE_OVERRIDES = """
            UNWIND $rows AS r
            MATCH (a:Method {uid: r.from}) MATCH (b:Method {uid: r.to})
            MERGE (a)-[x:OVERRIDES]->(b)
            RETURN count(x) AS written""";
    public static final String DELETE_TYPE_RELS = """
            UNWIND $rows AS r MATCH (:Class {uid: r.from})-[x]->(:Class {uid: r.to}) WHERE type(x) = r.kind DELETE x""";
    public static final String MERGE_EXTENDS = """
            UNWIND $rows AS r MATCH (a:Class {uid: r.from}) MATCH (b:Class {uid: r.to}) MERGE (a)-[x:EXTENDS]->(b) RETURN count(x) AS written""";
    public static final String MERGE_IMPLEMENTS = """
            UNWIND $rows AS r MATCH (a:Class {uid: r.from}) MATCH (b:Class {uid: r.to}) MERGE (a)-[x:IMPLEMENTS]->(b) RETURN count(x) AS written""";

    public static final String NODE_LABEL_COUNTS = """
            MATCH (n) WHERE n.repoId = $ns AND NOT n:IndexState AND NOT n:GraphUpdate
            RETURN labels(n) AS labels, count(*) AS v""";
    public static final String REL_TYPE_COUNTS = """
            MATCH (a)-[r]->() WHERE a.repoId = $ns AND NOT a:IndexState
            RETURN type(r) AS type, count(*) AS v""";
    public static final String UNRESOLVED_TOTALS = """
            MATCH (m:Method {repoId: $ns})
            RETURN sum(size(coalesce(m.unresolvedCalls, []))) AS unresolved,
                   sum(coalesce(m.unresolvedProjectCandidates, 0)) AS candidates""";

    // ---------------------------------------------------------------- impact traversal
    /** Reverse traversal step: callers of the frontier, plus overridden declarations (dynamic dispatch). */
    public static final String PREDECESSORS = """
            MATCH (caller:Method)-[r:CALLS]->(m:Method) WHERE m.uid IN $uids
            RETURN m.uid AS target, caller.uid AS source, 'CALLS' AS rel, r.kinds AS kinds, r.lines AS lines
            UNION ALL
            MATCH (m:Method)-[:OVERRIDES]->(sup:Method) WHERE m.uid IN $uids
            RETURN m.uid AS target, sup.uid AS source, 'OVERRIDDEN_BY' AS rel, ['DYNAMIC_DISPATCH'] AS kinds, [] AS lines""";
    public static final String METHODS_BY_UIDS = """
            MATCH (m:Method) WHERE m.uid IN $uids
            OPTIONAL MATCH (m)-[:DECLARED_IN]->(f:File)
            RETURN m {.*, filePath: f.path, fanIn: size([(m)<-[:CALLS]-(:Method) | 1])} AS m""";
    public static final String EDGES_AMONG = """
            MATCH (a:Method)-[r:CALLS|OVERRIDES]->(b:Method) WHERE a.uid IN $uids AND b.uid IN $uids
            RETURN a.uid AS from, b.uid AS to, type(r) AS rel""";
    public static final String METHODS_WITH_UNRESOLVED_NAMES = """
            MATCH (m:Method {repoId: $ns}) WHERE any(u IN m.unresolvedNames WHERE u IN $names)
            RETURN m.uid AS uid, [u IN m.unresolvedCalls WHERE any(n IN $names WHERE u STARTS WITH n + '@')] AS calls""";
    /** Variable-length equivalent of the BFS (documented; the service performs level-wise BFS for explanations). */
    public static final String IMPACT_PATHS_VARIABLE_LENGTH = """
            MATCH (changed:Method {uid: $uid})
            MATCH p = (impacted:Method)-[:CALLS*1..5]->(changed)
            RETURN impacted.uid, length(p) AS depth, [n IN nodes(p) | n.id] AS path ORDER BY depth""";
    public static final String SEARCH_METHODS = """
            MATCH (m:Method {repoId: $ns}) WHERE toLower(m.id) CONTAINS toLower($q)
            RETURN m {.id, .name, .classFqn, .signature, .isTest, .complexity} AS m LIMIT $limit""";

    // ---------------------------------------------------------------- tests / coverage
    public static final String TEST_METHODS_OF_CLASSES = """
            MATCH (t:Test {repoId: $ns}) WHERE t.classSimpleName IN $classNames
            RETURN t.uid AS uid, t.id AS id, t.classSimpleName AS cls""";
    public static final String TEST_METHODS_OF_CLASS_FQNS = """
            MATCH (t:Test {repoId: $ns}) WHERE t.classFqn IN $classFqns RETURN t.uid AS uid, t.classFqn AS cls""";
    public static final String COVERAGE_FOR_METHODS = """
            MATCH (t:Test)-[r:TESTS]->(m:Method) WHERE m.uid IN $uids
            RETURN t.uid AS test, m.uid AS method, r.source AS source, r.granularity AS granularity""";
    public static final String DELETE_COVERAGE = "MATCH (t:Method {repoId: $ns})-[r:TESTS]->() DELETE r";
    public static final String RESET_COVERED_FLAGS = "MATCH (m:Method {repoId: $ns}) REMOVE m.coveredByAnyTest";
    public static final String MERGE_COVERAGE = """
            UNWIND $rows AS r
            MATCH (t:Method {uid: r.test}) MATCH (m:Method {uid: r.method})
            MERGE (t)-[x:TESTS]->(m)
            SET x.source = 'JACOCO', x.confirmed = true, x.granularity = r.granularity, x.coveredLines = r.coveredLines
            RETURN count(x) AS written""";
    public static final String SET_COVERED_FLAGS = "UNWIND $uids AS u MATCH (m:Method {uid: u}) SET m.coveredByAnyTest = true";
    public static final String METHOD_LOOKUP_FOR_COVERAGE = """
            MATCH (m:Method {repoId: $ns}) RETURN m.uid AS uid, m.classFqn AS cls, m.name AS name, size(m.params) AS arity, m.inTestCode AS inTestCode""";

    // ---------------------------------------------------------------- history
    public static final String MINED_COMMITS = "MATCH (c:Commit {repoId: $ns}) WHERE c.mined RETURN c.sha AS sha";
    public static final String WRITE_COMMIT = """
            MERGE (c:Commit {uid: $uid})
            SET c += $props, c.repoId = $ns, c.mined = true
            WITH c
            UNWIND $methods AS mm
            MERGE (h:HistoricalMethod {uid: mm.uid})
            ON CREATE SET h.repoId = $ns, h.id = mm.id, h.classFqn = mm.classFqn, h.name = mm.name, h.isTest = mm.isTest
            MERGE (c)-[x:MODIFIES]->(h)
            SET x.changeType = mm.changeType""";
    public static final String RECOMPUTE_HISTORY_AGGREGATES = """
            MATCH (h:HistoricalMethod {repoId: $ns})
            OPTIONAL MATCH (c:Commit)-[:MODIFIES]->(h)
            WITH h, count(c) AS n, sum(CASE WHEN c.isBugFix THEN 1 ELSE 0 END) AS bugs, max(c.time) AS last
            SET h.changeCount = n, h.bugFixCount = bugs, h.lastChanged = last""";
    public static final String COMMIT_METHOD_SETS = """
            MATCH (c:Commit {repoId: $ns}) WHERE c.mined
            OPTIONAL MATCH (c)-[:MODIFIES]->(h:HistoricalMethod)
            RETURN c.sha AS sha, c.time AS time, c.isBugFix AS isBugFix, collect(h.id) AS ids ORDER BY c.time""";
    public static final String DELETE_CO_CHANGE = "MATCH (a:HistoricalMethod {repoId: $ns})-[r:CHANGED_WITH]->() DELETE r";
    public static final String MERGE_CO_CHANGE = """
            UNWIND $rows AS r
            MATCH (a:HistoricalMethod {uid: r.a}) MATCH (b:HistoricalMethod {uid: r.b})
            MERGE (a)-[x:CHANGED_WITH]->(b)
            SET x.support = r.support, x.confidenceAB = r.confAB, x.confidenceBA = r.confBA""";
    public static final String HISTORY_FOR_UIDS = """
            MATCH (h:HistoricalMethod) WHERE h.uid IN $uids
            RETURN h.uid AS uid, h.changeCount AS changeCount, h.bugFixCount AS bugFixCount, h.lastChanged AS lastChanged""";
    /** Co-change partners of the given methods; confidence is P(partner changes | method changes). */
    public static final String CO_CHANGE_PARTNERS = """
            MATCH (h:HistoricalMethod)-[r:CHANGED_WITH]-(o:HistoricalMethod) WHERE h.uid IN $uids
            WITH h, o, r, CASE WHEN startNode(r) = h THEN r.confidenceAB ELSE r.confidenceBA END AS conf
            WHERE r.support >= $minSupport AND conf >= $minConfidence
            RETURN h.uid AS source, o.uid AS partner, o.id AS partnerId, o.isTest AS partnerIsTest,
                   r.support AS support, conf AS confidence
            ORDER BY confidence DESC, support DESC""";
    public static final String TOP_CHANGED_METHODS = """
            MATCH (h:HistoricalMethod {repoId: $ns}) WHERE h.changeCount > 0
            OPTIONAL MATCH (m:Method {uid: h.uid})
            RETURN h.id AS id, h.changeCount AS changeCount, h.bugFixCount AS bugFixCount, m IS NOT NULL AS existsNow
            ORDER BY h.changeCount DESC, h.bugFixCount DESC LIMIT $limit""";
    public static final String TOP_BUGFIX_METHODS = """
            MATCH (h:HistoricalMethod {repoId: $ns}) WHERE h.bugFixCount > 0
            OPTIONAL MATCH (m:Method {uid: h.uid})
            RETURN h.id AS id, h.changeCount AS changeCount, h.bugFixCount AS bugFixCount, m IS NOT NULL AS existsNow
            ORDER BY h.bugFixCount DESC, h.changeCount DESC LIMIT $limit""";
    public static final String TOP_CO_CHANGE = """
            MATCH (a:HistoricalMethod {repoId: $ns})-[r:CHANGED_WITH]->(b:HistoricalMethod)
            RETURN a.uid AS aUid, b.uid AS bUid, a.id AS a, b.id AS b, r.support AS support,
                   r.confidenceAB AS confidenceAB, r.confidenceBA AS confidenceBA
            ORDER BY r.support DESC, (r.confidenceAB + r.confidenceBA) DESC LIMIT $limit""";
    public static final String CALL_DISTANCE = """
            MATCH (a:Method {uid: $a}), (b:Method {uid: $b})
            OPTIONAL MATCH p = shortestPath((a)-[:CALLS|OVERRIDES*..4]-(b))
            RETURN CASE WHEN p IS NULL THEN -1 ELSE length(p) END AS distance,
                   CASE WHEN p IS NULL THEN [] ELSE [n IN nodes(p) | n.id] END AS path""";
    public static final String HOTSPOT_CLASSES = """
            MATCH (h:HistoricalMethod {repoId: $ns}) WHERE h.changeCount > 0
            RETURN h.classFqn AS cls, sum(h.changeCount) AS changes, sum(h.bugFixCount) AS bugFixes, count(h) AS methods
            ORDER BY changes DESC LIMIT $limit""";
    public static final String COMMIT_SUMMARY = """
            MATCH (c:Commit {repoId: $ns}) WHERE c.mined
            RETURN count(c) AS commits, sum(CASE WHEN c.isBugFix THEN 1 ELSE 0 END) AS bugFixCommits,
                   min(c.time) AS firstTime, max(c.time) AS lastTime""";
    public static final String RECENT_COMMITS = """
            MATCH (c:Commit {repoId: $ns}) WHERE c.mined
            OPTIONAL MATCH (c)-[:MODIFIES]->(h)
            RETURN c.sha AS sha, c.message AS message, c.time AS time, c.isBugFix AS isBugFix, count(h) AS methods
            ORDER BY c.time DESC LIMIT $limit""";
}
