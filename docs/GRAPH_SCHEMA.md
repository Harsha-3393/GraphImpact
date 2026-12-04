# Neo4j graph schema and Cypher

Every node has `repoId` (the graph *namespace*: the repository id, or `<id>__eval` / `<id>__verify` for shadow graphs
used by evaluation and consistency checks) and a unique `uid = <namespace>::<local id>` protected by a uniqueness
constraint. All writes use `MERGE` on `uid`, so nodes and relationships are never duplicated.

## Nodes

| Label | Local id | Key properties |
|---|---|---|
| `Repository` | repository id | `name`, `path`, `createdAt` |
| `IndexState` | namespace | `commit` (indexed commit), `sourceRoots`, `updatedAt` |
| `GraphUpdate` | namespace::update::ts::sha | `fromCommit`, `toCommit`, `effectiveMode`, file/method/edge deltas, Neo4j counters, `durationMs` |
| `File` | relative path | `path`, `packageName`, `isTest`, `contentHash`, `referencedTypes` (for dependent-file detection), `parseProblems` |
| `Package` (module) | `pkg:<name>` | `name` |
| `Class` | FQN | `fqn`, `simpleName`, `packageName`, `kind` (CLASS, INTERFACE, ABSTRACT_CLASS, ENUM, RECORD), `isEntryPoint`, `annotations`, `inTestCode`, lines |
| `Method` (+ `Test` for test methods) | `Class#name(Types)` | `id`, `name`, `classFqn`, `signature`, `params`, `startLine`, `endLine`, `loc`, `complexity`, `bodyHash`, `isTest`, `inTestCode`, `isEntryPoint`, `isConstructor`, `isAbstract`, `isStatic`, `visibility`, `unresolvedCalls`, `unresolvedNames`, `unresolvedProjectCandidates`, `coveredByAnyTest` |
| `Commit` | sha | `sha`, `message`, `author`, `time` (epoch s), `isBugFix`, `skipReason`, `methodsChanged`, `mined` |
| `HistoricalMethod` | method id | `id`, `classFqn`, `name`, `isTest`, `changeCount`, `bugFixCount`, `lastChanged` |

`HistoricalMethod` shares the local id (and therefore the `uid`) scheme of `Method`, so current and historical data join
by `uid` without mixing history into the dependency graph; it also survives the deletion of the method.

## Relationships

| Type | From → To | Properties | Meaning |
|---|---|---|---|
| `CONTAINS` | Package → Class, File → Class, Class → Method | | structure |
| `DECLARED_IN` | Method → File | | where a method is declared |
| `CALLS` | Method → Method | `kinds` [METHOD_CALL, STATIC_CALL, CONSTRUCTOR_CALL, SUPER_OR_THIS_CONSTRUCTOR, METHOD_REFERENCE, FIELD_INITIALIZER], `lines`, `count` | resolved invocation |
| `OVERRIDES` | Method → Method | | implementation/override of a supertype declaration (dynamic dispatch) |
| `EXTENDS`, `IMPLEMENTS` | Class → Class | | resolved type hierarchy (project types only) |
| `TESTS` | Test → Method | `source`='JACOCO', `confirmed`=true, `granularity` (CLASS/METHOD), `coveredLines` | runtime-confirmed coverage |
| `MODIFIES` | Commit → HistoricalMethod | `changeType` (ADDED/MODIFIED/DELETED) | history |
| `CHANGED_WITH` | HistoricalMethod → HistoricalMethod | `support`, `confidenceAB`, `confidenceBA` | co-change (logical coupling; **not** a dependency) |
| `HAS_UPDATE` | IndexState → GraphUpdate | | graph update tracking |

Package-level dependencies are derived, not stored:

```cypher
MATCH (p1:Package {repoId:$ns})-[:CONTAINS]->(:Class)-[:CONTAINS]->(:Method)-[:CALLS]->(:Method)<-[:CONTAINS]-(:Class)<-[:CONTAINS]-(p2:Package)
WHERE p1 <> p2
RETURN p1.name AS from, p2.name AS to, count(*) AS calls ORDER BY calls DESC
```

## Useful exploration queries (Neo4j Browser)

```cypher
// direct and transitive callers of a method (what the BFS computes, without explanations)
MATCH p = (caller:Method)-[:CALLS*1..5]->(m:Method {id:'com.shop.payment.PaymentService#calculateTotal(Order)'})
RETURN p LIMIT 50;

// implementations reachable through dynamic dispatch
MATCH (impl:Method)-[:OVERRIDES]->(decl:Method)<-[:CALLS]-(caller) RETURN impl.id, decl.id, caller.id;

// unresolved calls that might target project code
MATCH (m:Method) WHERE m.unresolvedProjectCandidates > 0 RETURN m.id, m.unresolvedCalls;

// graph update history
MATCH (:IndexState)-[:HAS_UPDATE]->(u) RETURN u ORDER BY u.timestamp DESC;
```

## All Cypher used by the application

The following section is generated from `backend/src/main/java/com/graphimpact/graph/CypherQueries.java`.

### Schema (constraints and indexes)

```cypher
CREATE CONSTRAINT repository_uid IF NOT EXISTS FOR (n:Repository) REQUIRE n.uid IS UNIQUE;
CREATE CONSTRAINT index_state_uid IF NOT EXISTS FOR (n:IndexState) REQUIRE n.uid IS UNIQUE;
CREATE CONSTRAINT file_uid IF NOT EXISTS FOR (n:File) REQUIRE n.uid IS UNIQUE;
CREATE CONSTRAINT package_uid IF NOT EXISTS FOR (n:Package) REQUIRE n.uid IS UNIQUE;
CREATE CONSTRAINT class_uid IF NOT EXISTS FOR (n:Class) REQUIRE n.uid IS UNIQUE;
CREATE CONSTRAINT method_uid IF NOT EXISTS FOR (n:Method) REQUIRE n.uid IS UNIQUE;
CREATE CONSTRAINT commit_uid IF NOT EXISTS FOR (n:Commit) REQUIRE n.uid IS UNIQUE;
CREATE CONSTRAINT hist_method_uid IF NOT EXISTS FOR (n:HistoricalMethod) REQUIRE n.uid IS UNIQUE;
CREATE CONSTRAINT graph_update_uid IF NOT EXISTS FOR (n:GraphUpdate) REQUIRE n.uid IS UNIQUE;
CREATE INDEX method_repo IF NOT EXISTS FOR (n:Method) ON (n.repoId);
CREATE INDEX method_repo_name IF NOT EXISTS FOR (n:Method) ON (n.repoId, n.name);
CREATE INDEX method_repo_class IF NOT EXISTS FOR (n:Method) ON (n.repoId, n.classFqn);
CREATE INDEX class_repo IF NOT EXISTS FOR (n:Class) ON (n.repoId);
CREATE INDEX file_repo IF NOT EXISTS FOR (n:File) ON (n.repoId);
CREATE INDEX commit_repo IF NOT EXISTS FOR (n:Commit) ON (n.repoId);
CREATE INDEX hist_repo IF NOT EXISTS FOR (n:HistoricalMethod) ON (n.repoId);
```

### Registry and index state

**UPSERT_REPOSITORY**
```cypher
MERGE (r:Repository {uid: $id})
ON CREATE SET r.createdAt = timestamp()
SET r.name = $name, r.path = $path, r.updatedAt = timestamp()
```
**SET_INDEX_STATE**
```cypher
MERGE (s:IndexState {uid: $ns})
SET s.repoId = $ns, s.commit = $commit, s.sourceRoots = $sourceRoots, s.updatedAt = timestamp()
```
**RECORD_GRAPH_UPDATE**
```cypher
MATCH (s:IndexState {uid: $ns})
CREATE (u:GraphUpdate {uid: $uid}) SET u += $props, u.repoId = $ns
MERGE (s)-[:HAS_UPDATE]->(u)
```
**LIST_GRAPH_UPDATES**
```cypher
MATCH (:IndexState {uid: $ns})-[:HAS_UPDATE]->(u:GraphUpdate)
RETURN u {.*} AS u ORDER BY u.timestamp DESC LIMIT $limit
```
**FIND_REPOSITORY**
```cypher
MATCH (r:Repository {uid: $id}) RETURN r.uid AS id, r.name AS name, r.path AS path, r.createdAt AS createdAt
```
**LIST_REPOSITORIES**
```cypher
MATCH (r:Repository) RETURN r.uid AS id, r.name AS name, r.path AS path, r.createdAt AS createdAt ORDER BY r.createdAt
```
**DELETE_REPOSITORY**
```cypher
MATCH (r:Repository {uid: $id}) DETACH DELETE r
```
**GET_INDEX_STATE**
```cypher
MATCH (s:IndexState {uid: $ns}) RETURN s.commit AS commit, s.sourceRoots AS sourceRoots, s.updatedAt AS updatedAt
```
### Creating, updating and deleting the structural graph

**METHOD_NAMES_OUTSIDE_FILES**
```cypher
MATCH (m:Method {repoId: $ns})-[:DECLARED_IN]->(f:File) WHERE NOT f.uid IN $fileUids
RETURN DISTINCT m.name AS name
```
**CLASSES_IN_FILES**
```cypher
MATCH (f:File)-[:CONTAINS]->(c:Class) WHERE f.uid IN $fileUids
RETURN c.fqn AS fqn, c.simpleName AS simpleName
```
**METHOD_NAMES_IN_FILES**
```cypher
MATCH (m:Method)-[:DECLARED_IN]->(f:File) WHERE f.uid IN $fileUids RETURN DISTINCT m.name AS name
```
**FILES_DEPENDING_ON_FILES**
```cypher
MATCH (target:Method)-[:DECLARED_IN]->(tf:File) WHERE tf.uid IN $fileUids
MATCH (src:Method)-[:CALLS|OVERRIDES]->(target)
MATCH (src)-[:DECLARED_IN]->(sf:File)
WHERE NOT sf.uid IN $fileUids
RETURN DISTINCT sf.path AS path
```
**FILES_REFERENCING_TYPES**
```cypher
MATCH (f:File {repoId: $ns}) WHERE any(t IN f.referencedTypes WHERE t IN $typeNames)
RETURN f.path AS path
```
**FILES_WITH_UNRESOLVED_NAMES**
```cypher
MATCH (m:Method {repoId: $ns}) WHERE any(u IN m.unresolvedNames WHERE u IN $names)
MATCH (m)-[:DECLARED_IN]->(f:File) RETURN DISTINCT f.path AS path
```
**DELETE_METHODS_OF_FILES**
```cypher
MATCH (m:Method)-[:DECLARED_IN]->(f:File) WHERE f.uid IN $fileUids DETACH DELETE m
```
**DELETE_CLASSES_OF_FILES**
```cypher
MATCH (f:File)-[:CONTAINS]->(c:Class) WHERE f.uid IN $fileUids DETACH DELETE c
```
**DELETE_STALE_METHODS**
```cypher
MATCH (m:Method)-[:DECLARED_IN]->(f:File) WHERE f.uid IN $fileUids AND NOT m.uid IN $keep
DETACH DELETE m
```
**DELETE_STALE_CLASSES**
```cypher
MATCH (f:File)-[:CONTAINS]->(c:Class) WHERE f.uid IN $fileUids AND NOT c.uid IN $keep
DETACH DELETE c
```
**DELETE_STALE_DECLARED_IN**
```cypher
MATCH (m:Method)-[r:DECLARED_IN]->(f:File) WHERE f.uid IN $fileUids AND NOT (m.uid + '|' + f.uid) IN $keepPairs
DELETE r
```
**DELETE_STALE_FILE_CONTAINS**
```cypher
MATCH (f:File)-[r:CONTAINS]->(c:Class) WHERE f.uid IN $fileUids AND NOT (f.uid + '|' + c.uid) IN $keepPairs
DELETE r
```
**EXISTING_METHODS_IN_FILES**
```cypher
MATCH (m:Method)-[:DECLARED_IN]->(f:File) WHERE f.uid IN $fileUids
RETURN m.uid AS uid, m.bodyHash AS bodyHash, m.startLine AS startLine, m.endLine AS endLine,
       m.isTest AS isTest, m.isEntryPoint AS isEntryPoint, f.uid AS fileUid
```
**UPSERT_FILES**
```cypher
UNWIND $rows AS r
MERGE (f:File {uid: r.uid})
SET f += r.props, f.repoId = $ns
```
**UPSERT_CLASSES**
```cypher
UNWIND $rows AS r
MERGE (c:Class {uid: r.uid})
SET c += r.props, c.repoId = $ns
WITH c, r
MERGE (p:Package {uid: r.packageUid})
ON CREATE SET p.repoId = $ns, p.name = r.props.packageName
MERGE (p)-[:CONTAINS]->(c)
WITH c, r
MATCH (f:File {uid: r.fileUid})
MERGE (f)-[:CONTAINS]->(c)
```
**UPSERT_METHODS**
```cypher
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
MERGE (m)-[:DECLARED_IN]->(f)
```
**SET_UNRESOLVED**
```cypher
UNWIND $rows AS r
MATCH (m:Method {uid: r.uid})
SET m.unresolvedCalls = r.calls, m.unresolvedNames = r.names, m.unresolvedProjectCandidates = r.candidates
```
**EXISTING_CALLS_FROM_FILES**
```cypher
MATCH (m:Method)-[:DECLARED_IN]->(f:File) WHERE f.uid IN $fileUids
MATCH (m)-[r:CALLS]->(t:Method)
RETURN m.uid AS from, t.uid AS to, r.kinds AS kinds, r.lines AS lines
```
**EXISTING_OVERRIDES_FROM_FILES**
```cypher
MATCH (m:Method)-[:DECLARED_IN]->(f:File) WHERE f.uid IN $fileUids
MATCH (m)-[r:OVERRIDES]->(t:Method)
RETURN m.uid AS from, t.uid AS to
```
**EXISTING_TYPE_RELS_FROM_FILES**
```cypher
MATCH (f:File)-[:CONTAINS]->(c:Class) WHERE f.uid IN $fileUids
MATCH (c)-[r:EXTENDS|IMPLEMENTS]->(t:Class)
RETURN c.uid AS from, t.uid AS to, type(r) AS kind
```
**DELETE_CALLS**
```cypher
UNWIND $rows AS r MATCH (:Method {uid: r.from})-[x:CALLS]->(:Method {uid: r.to}) DELETE x
```
**MERGE_CALLS**
```cypher
UNWIND $rows AS r
MATCH (a:Method {uid: r.from}) MATCH (b:Method {uid: r.to})
MERGE (a)-[x:CALLS]->(b)
SET x.kinds = r.kinds, x.lines = r.lines, x.count = r.count
RETURN count(x) AS written
```
**DELETE_OVERRIDES**
```cypher
UNWIND $rows AS r MATCH (:Method {uid: r.from})-[x:OVERRIDES]->(:Method {uid: r.to}) DELETE x
```
**MERGE_OVERRIDES**
```cypher
UNWIND $rows AS r
MATCH (a:Method {uid: r.from}) MATCH (b:Method {uid: r.to})
MERGE (a)-[x:OVERRIDES]->(b)
RETURN count(x) AS written
```
**DELETE_TYPE_RELS**
```cypher
UNWIND $rows AS r MATCH (:Class {uid: r.from})-[x]->(:Class {uid: r.to}) WHERE type(x) = r.kind DELETE x
```
**MERGE_EXTENDS**
```cypher
UNWIND $rows AS r MATCH (a:Class {uid: r.from}) MATCH (b:Class {uid: r.to}) MERGE (a)-[x:EXTENDS]->(b) RETURN count(x) AS written
```
**MERGE_IMPLEMENTS**
```cypher
UNWIND $rows AS r MATCH (a:Class {uid: r.from}) MATCH (b:Class {uid: r.to}) MERGE (a)-[x:IMPLEMENTS]->(b) RETURN count(x) AS written
```
**NODE_LABEL_COUNTS**
```cypher
MATCH (n) WHERE n.repoId = $ns AND NOT n:IndexState AND NOT n:GraphUpdate
RETURN labels(n) AS labels, count(*) AS v
```
**REL_TYPE_COUNTS**
```cypher
MATCH (a)-[r]->() WHERE a.repoId = $ns AND NOT a:IndexState
RETURN type(r) AS type, count(*) AS v
```
**UNRESOLVED_TOTALS**
```cypher
MATCH (m:Method {repoId: $ns})
RETURN sum(size(coalesce(m.unresolvedCalls, []))) AS unresolved,
       sum(coalesce(m.unresolvedProjectCandidates, 0)) AS candidates
```
**CLASS_FQNS**
```cypher
MATCH (c:Class {repoId: $ns}) RETURN c.fqn AS fqn, c.simpleName AS simpleName
```
**FILE_COUNT**
```cypher
MATCH (f:File {repoId: $ns}) RETURN count(f) AS n
```
**DELETE_FILES**
```cypher
MATCH (f:File) WHERE f.uid IN $fileUids DETACH DELETE f
```
**DELETE_EMPTY_PACKAGES**
```cypher
MATCH (p:Package {repoId: $ns}) WHERE NOT (p)-[:CONTAINS]->() DETACH DELETE p
```
**deleteBatch(label)** (repeated until 0 rows)
```cypher
MATCH (n:<Label> {repoId: $ns}) WITH n LIMIT 5000 DETACH DELETE n RETURN count(*) AS deleted
```
### Impact traversal

**PREDECESSORS**
```cypher
MATCH (caller:Method)-[r:CALLS]->(m:Method) WHERE m.uid IN $uids
RETURN m.uid AS target, caller.uid AS source, 'CALLS' AS rel, r.kinds AS kinds, r.lines AS lines
UNION ALL
MATCH (m:Method)-[:OVERRIDES]->(sup:Method) WHERE m.uid IN $uids
RETURN m.uid AS target, sup.uid AS source, 'OVERRIDDEN_BY' AS rel, ['DYNAMIC_DISPATCH'] AS kinds, [] AS lines
```
**METHODS_BY_UIDS**
```cypher
MATCH (m:Method) WHERE m.uid IN $uids
OPTIONAL MATCH (m)-[:DECLARED_IN]->(f:File)
RETURN m {.*, filePath: f.path, fanIn: size([(m)<-[:CALLS]-(:Method) | 1])} AS m
```
**EDGES_AMONG**
```cypher
MATCH (a:Method)-[r:CALLS|OVERRIDES]->(b:Method) WHERE a.uid IN $uids AND b.uid IN $uids
RETURN a.uid AS from, b.uid AS to, type(r) AS rel
```
**METHODS_WITH_UNRESOLVED_NAMES**
```cypher
MATCH (m:Method {repoId: $ns}) WHERE any(u IN m.unresolvedNames WHERE u IN $names)
RETURN m.uid AS uid, [u IN m.unresolvedCalls WHERE any(n IN $names WHERE u STARTS WITH n + '@')] AS calls
```
**IMPACT_PATHS_VARIABLE_LENGTH**
```cypher
MATCH (changed:Method {uid: $uid})
MATCH p = (impacted:Method)-[:CALLS*1..5]->(changed)
RETURN impacted.uid, length(p) AS depth, [n IN nodes(p) | n.id] AS path ORDER BY depth
```
**SEARCH_METHODS**
```cypher
MATCH (m:Method {repoId: $ns}) WHERE toLower(m.id) CONTAINS toLower($q)
RETURN m {.id, .name, .classFqn, .signature, .isTest, .complexity} AS m LIMIT $limit
```
### Tests and coverage

**TEST_METHODS_OF_CLASSES**
```cypher
MATCH (t:Test {repoId: $ns}) WHERE t.classSimpleName IN $classNames
RETURN t.uid AS uid, t.id AS id, t.classSimpleName AS cls
```
**TEST_METHODS_OF_CLASS_FQNS**
```cypher
MATCH (t:Test {repoId: $ns}) WHERE t.classFqn IN $classFqns RETURN t.uid AS uid, t.classFqn AS cls
```
**COVERAGE_FOR_METHODS**
```cypher
MATCH (t:Test)-[r:TESTS]->(m:Method) WHERE m.uid IN $uids
RETURN t.uid AS test, m.uid AS method, r.source AS source, r.granularity AS granularity
```
**MERGE_COVERAGE**
```cypher
UNWIND $rows AS r
MATCH (t:Method {uid: r.test}) MATCH (m:Method {uid: r.method})
MERGE (t)-[x:TESTS]->(m)
SET x.source = 'JACOCO', x.confirmed = true, x.granularity = r.granularity, x.coveredLines = r.coveredLines
RETURN count(x) AS written
```
**METHOD_LOOKUP_FOR_COVERAGE**
```cypher
MATCH (m:Method {repoId: $ns}) RETURN m.uid AS uid, m.classFqn AS cls, m.name AS name, size(m.params) AS arity, m.inTestCode AS inTestCode
```
**DELETE_COVERAGE**
```cypher
MATCH (t:Method {repoId: $ns})-[r:TESTS]->() DELETE r
```
**RESET_COVERED_FLAGS**
```cypher
MATCH (m:Method {repoId: $ns}) REMOVE m.coveredByAnyTest
```
**SET_COVERED_FLAGS**
```cypher
UNWIND $uids AS u MATCH (m:Method {uid: u}) SET m.coveredByAnyTest = true
```
### History

**WRITE_COMMIT**
```cypher
MERGE (c:Commit {uid: $uid})
SET c += $props, c.repoId = $ns, c.mined = true
WITH c
UNWIND $methods AS mm
MERGE (h:HistoricalMethod {uid: mm.uid})
ON CREATE SET h.repoId = $ns, h.id = mm.id, h.classFqn = mm.classFqn, h.name = mm.name, h.isTest = mm.isTest
MERGE (c)-[x:MODIFIES]->(h)
SET x.changeType = mm.changeType
```
**RECOMPUTE_HISTORY_AGGREGATES**
```cypher
MATCH (h:HistoricalMethod {repoId: $ns})
OPTIONAL MATCH (c:Commit)-[:MODIFIES]->(h)
WITH h, count(c) AS n, sum(CASE WHEN c.isBugFix THEN 1 ELSE 0 END) AS bugs, max(c.time) AS last
SET h.changeCount = n, h.bugFixCount = bugs, h.lastChanged = last
```
**COMMIT_METHOD_SETS**
```cypher
MATCH (c:Commit {repoId: $ns}) WHERE c.mined
OPTIONAL MATCH (c)-[:MODIFIES]->(h:HistoricalMethod)
RETURN c.sha AS sha, c.time AS time, c.isBugFix AS isBugFix, collect(h.id) AS ids ORDER BY c.time
```
**MERGE_CO_CHANGE**
```cypher
UNWIND $rows AS r
MATCH (a:HistoricalMethod {uid: r.a}) MATCH (b:HistoricalMethod {uid: r.b})
MERGE (a)-[x:CHANGED_WITH]->(b)
SET x.support = r.support, x.confidenceAB = r.confAB, x.confidenceBA = r.confBA
```
**HISTORY_FOR_UIDS**
```cypher
MATCH (h:HistoricalMethod) WHERE h.uid IN $uids
RETURN h.uid AS uid, h.changeCount AS changeCount, h.bugFixCount AS bugFixCount, h.lastChanged AS lastChanged
```
**CO_CHANGE_PARTNERS**
```cypher
MATCH (h:HistoricalMethod)-[r:CHANGED_WITH]-(o:HistoricalMethod) WHERE h.uid IN $uids
WITH h, o, r, CASE WHEN startNode(r) = h THEN r.confidenceAB ELSE r.confidenceBA END AS conf
WHERE r.support >= $minSupport AND conf >= $minConfidence
RETURN h.uid AS source, o.uid AS partner, o.id AS partnerId, o.isTest AS partnerIsTest,
       r.support AS support, conf AS confidence
ORDER BY confidence DESC, support DESC
```
**TOP_CHANGED_METHODS**
```cypher
MATCH (h:HistoricalMethod {repoId: $ns}) WHERE h.changeCount > 0
OPTIONAL MATCH (m:Method {uid: h.uid})
RETURN h.id AS id, h.changeCount AS changeCount, h.bugFixCount AS bugFixCount, m IS NOT NULL AS existsNow
ORDER BY h.changeCount DESC, h.bugFixCount DESC LIMIT $limit
```
**TOP_BUGFIX_METHODS**
```cypher
MATCH (h:HistoricalMethod {repoId: $ns}) WHERE h.bugFixCount > 0
OPTIONAL MATCH (m:Method {uid: h.uid})
RETURN h.id AS id, h.changeCount AS changeCount, h.bugFixCount AS bugFixCount, m IS NOT NULL AS existsNow
ORDER BY h.bugFixCount DESC, h.changeCount DESC LIMIT $limit
```
**TOP_CO_CHANGE**
```cypher
MATCH (a:HistoricalMethod {repoId: $ns})-[r:CHANGED_WITH]->(b:HistoricalMethod)
RETURN a.uid AS aUid, b.uid AS bUid, a.id AS a, b.id AS b, r.support AS support,
       r.confidenceAB AS confidenceAB, r.confidenceBA AS confidenceBA
ORDER BY r.support DESC, (r.confidenceAB + r.confidenceBA) DESC LIMIT $limit
```
**CALL_DISTANCE**
```cypher
MATCH (a:Method {uid: $a}), (b:Method {uid: $b})
OPTIONAL MATCH p = shortestPath((a)-[:CALLS|OVERRIDES*..4]-(b))
RETURN CASE WHEN p IS NULL THEN -1 ELSE length(p) END AS distance,
       CASE WHEN p IS NULL THEN [] ELSE [n IN nodes(p) | n.id] END AS path
```
**HOTSPOT_CLASSES**
```cypher
MATCH (h:HistoricalMethod {repoId: $ns}) WHERE h.changeCount > 0
RETURN h.classFqn AS cls, sum(h.changeCount) AS changes, sum(h.bugFixCount) AS bugFixes, count(h) AS methods
ORDER BY changes DESC LIMIT $limit
```
**COMMIT_SUMMARY**
```cypher
MATCH (c:Commit {repoId: $ns}) WHERE c.mined
RETURN count(c) AS commits, sum(CASE WHEN c.isBugFix THEN 1 ELSE 0 END) AS bugFixCommits,
       min(c.time) AS firstTime, max(c.time) AS lastTime
```
**RECENT_COMMITS**
```cypher
MATCH (c:Commit {repoId: $ns}) WHERE c.mined
OPTIONAL MATCH (c)-[:MODIFIES]->(h)
RETURN c.sha AS sha, c.message AS message, c.time AS time, c.isBugFix AS isBugFix, count(h) AS methods
ORDER BY c.time DESC LIMIT $limit
```
**MINED_COMMITS**
```cypher
MATCH (c:Commit {repoId: $ns}) WHERE c.mined RETURN c.sha AS sha
```
**DELETE_CO_CHANGE**
```cypher
MATCH (a:HistoricalMethod {repoId: $ns})-[r:CHANGED_WITH]->() DELETE r
```
