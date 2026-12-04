# GraphImpact architecture

> Fresh implementation of the GraphImpact concept (not an extension of an earlier code base).

## 1. Overview

```mermaid
flowchart TD
    UI[React dashboard<br/>Cytoscape.js] -->|REST /api| API[Spring Boot controllers]
    API --> REG[RepositoryRegistryService]
    API --> IMPACT[ImpactAnalysisService]
    API --> HIST[HistoricalAnalysisService]
    API --> EVAL[EvaluationService]
    API --> COV[CoverageImportService]

    IMPACT --> UPD[IncrementalGraphUpdateService]
    IMPACT --> DIFF[MethodDiffService]
    IMPACT --> RISK[RiskAssessmentService<br/>RiskModel]
    IMPACT --> TESTS[TestRecommendationService]

    UPD --> GIT[GitAnalysisService<br/>JGit]
    UPD --> SNAP[SnapshotWorkspace]
    UPD --> SRC[SourceAnalysisService<br/>JavaParser]
    UPD --> RES[DependencyResolutionService<br/>JavaParser Symbol Solver]
    DIFF --> GIT
    DIFF --> SRC
    HIST --> DIFF

    UPD --> NEO[Neo4jGraphService]
    IMPACT --> NEO
    HIST --> NEO
    TESTS --> NEO
    COV --> NEO
    NEO --> DB[(Neo4j)]
    EVAL --> UPD
    EVAL --> CONS[GraphConsistencyService]
    CONS --> UPD
```

| Service | Responsibility |
|---|---|
| `GitAnalysisService` | Opens/validates repositories, resolves revisions, diffs commits with rename detection, reads file contents from the object database (never from the work tree). |
| `SourceAnalysisService` | Parse-only analysis: named types, methods/constructors, method identities, normalised body hashes, cyclomatic complexity, test/entry-point detection, field references, referenced type names. |
| `DependencyResolutionService` | Symbol-solver based resolution of calls, static calls, constructor calls, `this(..)`/`super(..)`, method references, field-initialiser calls, EXTENDS/IMPLEMENTS and OVERRIDES (generic-substitution aware). Unresolved calls are recorded, never guessed. |
| `IncrementalGraphUpdateService` | Keeps a Neo4j namespace consistent with a commit: full build or incremental update (see §3). |
| `SnapshotWorkspace` | Materialised Java sources of the indexed commit (needed by the symbol solver), patched incrementally. |
| `GraphConsistencyService` | Rebuilds a commit from scratch in a shadow namespace and compares it element-by-element with the incrementally maintained graph. |
| `Neo4jGraphService` / `CypherQueries` | All Cypher, batched UNWIND writes, measured write counters. |
| `MethodDiffService` | Method-level change sets between any two commits. |
| `ImpactAnalysisService` | Seeds → reverse BFS → explanations, history candidates, risk features, visual graph. |
| `RiskAssessmentService` / `RiskModel` | Pluggable risk models; `WeightedHeuristicRiskModel` is the default. |
| `TestRecommendationService` | Evidence-based test ranking. |
| `CoverageImportService` | JaCoCo XML → confirmed `TESTS` relationships. |
| `HistoricalAnalysisService` | Method-level history mining, bug-fix involvement, co-change, propagation patterns. |
| `EvaluationService` | Reproducible experiments E1–E3 (see EVALUATION.md). |

## 2. Method identity (accurate dependency resolution)

Every method is identified by `<declaring class FQN>#<name>(<simple erased parameter types>)`, constructors use
`<init>`, e.g. `com.shop.payment.PaymentService#processPayment(Order,String)`.

- Overloads and same-named methods in different classes are different nodes.
- The same identity is produced by parse-only analysis (from the declaration AST) and by symbol resolution: for
  source declarations the resolver maps the resolved declaration back to its AST and reuses the parse-only rule; for
  library declarations it uses `describeType()` of each parameter. `List<Order>` and `java.util.List<com.shop.Order>`
  both normalise to `List`; varargs become arrays.
- Limitation: two overloads differing only by parameter types with the same simple name from different packages would
  collide; this is rare and documented.

Call kinds stored on `CALLS` edges: `METHOD_CALL`, `STATIC_CALL`, `CONSTRUCTOR_CALL`, `SUPER_OR_THIS_CONSTRUCTOR`,
`METHOD_REFERENCE`, `FIELD_INITIALIZER` (calls in instance field initialisers/initialiser blocks are attributed to
every constructor, because that is where they execute). Calls inside lambdas and anonymous classes are attributed to
the enclosing named method. Calls to JDK/library methods are counted as external and not stored.

Calls the solver cannot resolve are stored on the calling method (`unresolvedCalls`, `unresolvedNames`) and flagged
as *project candidates* when a project method with the same name exists. No edge is ever invented.

Dynamic dispatch: `CALLS` points to the statically resolved declaration (often an interface method). Each implementing
or overriding method has an `OVERRIDES` edge to the declaration it overrides, computed from the resolved ancestors
with substituted type arguments (so `OrderRepo.save(Order)` overrides `Repo<T>.save(T)`).

## 3. Incremental dependency graph maintenance

```mermaid
sequenceDiagram
    participant U as Updater
    participant G as Git (JGit)
    participant W as Snapshot
    participant N as Neo4j
    participant R as Resolver
    U->>N: read IndexState(namespace) = C1
    U->>G: diff C1..C2 (rename detection, *.java)
    alt no index / FULL / snapshot missing / >60% files changed (AUTO)
        U->>N: wipe structural nodes
        U->>W: materialise all files of C2
        U->>R: resolve all files
    else incremental
        U->>W: write added/modified/renamed-to files, delete removed ones
        U->>N: dependents = files with CALLS/OVERRIDES into touched files<br/>∪ files referencing touched types<br/>∪ files with unresolved calls named like old/new methods
        U->>N: snapshot previous method state of touched files
        U->>N: delete removed files (keep methods that moved to written files)
        U->>R: resolve written files + dependent files
        U->>N: classify methods added/modified/moved/unchanged, write only changed ones
        U->>N: delete stale methods/classes/DECLARED_IN/CONTAINS
        U->>N: sync CALLS/OVERRIDES/EXTENDS/IMPLEMENTS by set difference
    end
    U->>N: set IndexState = C2, record :GraphUpdate with measured statistics
```

Properties of the algorithm (what is and is not incremental):

- **Incremental:** Git diff, snapshot patching, parsing and symbol resolution of changed + dependent files only,
  Neo4j writes limited to changed nodes and changed edges. Unchanged methods keep their nodes and their incoming edges
  from unaffected files; renamed/moved classes keep node identity.
- **Not incremental:** the first index of a namespace, `FULL` mode, a missing snapshot, and AUTO mode when the change
  exceeds `full-rebuild-threshold` (reason is reported). The symbol solver's type cache is rebuilt per update run.
- **Why dependents are needed:** a change in a type can change how *unchanged* callers resolve (new overload, removed
  method, changed supertype). Re-resolving their outgoing edges keeps the graph consistent. The dependent-file rule is
  a conservative heuristic; `GraphConsistencyService` verifies equality with a full rebuild (the integration tests
  do this at every sample commit, and evaluation E1 does it at every step of a real history).
- **Tracking:** each update creates a `(:IndexState)-[:HAS_UPDATE]->(:GraphUpdate)` node with mode, commits, file
  counts, method/edge deltas, Neo4j counters and timings.
- **Concurrency:** updates are serialised per namespace with a lock.

## 4. Explainable impact analysis

1. Graph brought to the target commit (AUTO mode).
2. `MethodDiffService` compares the old/new versions of changed files: methods are matched by identity across all
   changed files (moves are not reported), comments and formatting are ignored via normalised hashes, ADDED/DELETED
   pairs in the same class with the same name are linked as likely signature changes, and changed fields/constants/
   initialisers turn unchanged methods that use them into `FIELD_DEPENDENCY` seeds.
3. Seeds = added, modified and field-dependent **production** methods present in the target graph.
4. Level-wise reverse BFS from all seeds:
   `predecessors(m) = { callers c : (c)-[:CALLS]->(m) } ∪ { s : (m)-[:OVERRIDES]->(s) }`.
   The first discovery of a method fixes its minimal depth and the shortest explanation path; further discoveries
   at the same depth increment `shortestPathCount` and add to `reachedFromChanges`. Test code is traversed too (so
   tests that reach the change through test helpers are found) but reported separately from production impact. Traversal stops at `maxDepth` or `max-impacted-methods` (then `truncated=true`).
5. For every impacted method the response contains the original changed method, the direct dependency, the full path
   (each step with relation type, call kinds and source lines), the depth and a generated natural-language reason.
6. Deleted methods: methods still holding unresolved calls with the deleted name are reported as possibly broken.
7. History candidates: co-change partners of the seeds that are *not* reachable structurally are listed separately as
   logical coupling.

## 5. Risk model

`RiskModel` is an interface; `WeightedHeuristicRiskModel` (`weighted-heuristic-v1`) computes

`score = 100 · Σ wᵢ·nᵢ / Σ wᵢ` over **available** factors, nᵢ ∈ [0,1]:

| Factor | Raw value | Normalisation |
|---|---|---|
| IMPACT_BREADTH | impacted production methods | ln(1+x)/ln(1+50) |
| PROPAGATION_DEPTH | max reached depth | x/5 |
| FAN_IN | max direct callers of a changed method | ln(1+x)/ln(1+20) |
| CHANGE_FREQUENCY | mean past changes of changed methods | ln(1+x)/ln(1+10) |
| BUG_FIX_HISTORY | max bug-fix commits touching a changed method | x/3 |
| COMPLEXITY | max cyclomatic complexity of changed methods | (x−1)/15 |
| CRITICALITY | configured module criticality; entry point impacted | as configured |
| TEST_GAP | share of changed methods without coverage/call-graph test evidence | x |
| MISSED_CO_CHANGE | share of strong co-change partners (conf ≥ 0.5, support ≥ 2) not changed | x |

Unavailable factors (e.g. history not mined) are shown with `available=false` and excluded from the weight sum.
Categories: LOW < 25 ≤ MEDIUM < 50 ≤ HIGH < 75 ≤ CRITICAL. All numbers are configurable. `RiskFeatures` is a
model-independent feature vector so a learned model can be added as another `RiskModel` bean.

Impacted methods also receive a heuristic *priority* (depth, fan-in, history, entry point) to order review.

## 6. Test recommendation

Evidence per candidate test (each item states its type, score, target and a sentence):

| Evidence | Confirmed? | Score |
|---|---|---|
| JACOCO_COVERAGE (per-test report covers a changed / impacted method) | **yes** | 1.0 / 0.7÷depth |
| STATIC_CALL_PATH (test reaches a changed method through resolved calls) | no | 0.9÷path length |
| CHANGED_TEST (test or its fixture changed) | no | 0.8 |
| NAMING_CONVENTION (FooTest/FooTests/TestFoo/FooIT for changed class Foo) | no | 0.4 |
| HISTORICAL_CO_CHANGE (test changed together with a changed method) | no | 0.5·confidence |

Combined with noisy-OR, `score = 1 − Π(1 − sᵢ)`; category CONFIRMED_COVERAGE / STATIC_CALL_GRAPH / HEURISTIC.

## 7. Historical analysis

First-parent history (merges skipped) is mined commit by commit with `MethodDiffService`;
`(:Commit)-[:MODIFIES {changeType}]->(:HistoricalMethod)`. Aggregates: `changeCount`, `bugFixCount`, `lastChanged`.
Co-change: for commits touching 1–30 methods, pair support and directional confidence
`conf(A→B) = support(A,B)/changes(A)` (Zimmermann et al. style association rules). Stored as `CHANGED_WITH` between
`HistoricalMethod` nodes — a separate node label, so historical association never mixes with `CALLS`.
Propagation patterns classify frequent pairs as STRUCTURAL_PROPAGATION (dependency path ≤ 4) or
LOGICAL_COUPLING_ONLY. Mining is incremental (mined commits are skipped).

## 8. Frontend

React 18 single-page app (`frontend/src`). All data comes from the REST API; there is no sample or mock data in the
UI. Tabs: Overview, Impact graph (Cytoscape + dagre layout, click a node to see its explanation path), Explanations,
Tests, History, Graph updates (statistics, update history, consistency check), Evaluation (E1–E3).

## 9. Error handling, logging, configuration

- Domain exceptions carry a status (400 invalid repository/request, 404 unknown repository/analysis, 422 Git errors,
  500 analysis errors) and are returned as RFC 7807 problem details.
- Parse problems are reported per file; unresolved calls/supertypes are counted and listed.
- Logging via SLF4J; every graph update logs a one-line summary.
- `GraphImpactProperties` binds all `graphimpact.*` settings; credentials come only from the environment.
