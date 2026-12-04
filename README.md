# GraphImpact

**An Incremental, Explainable and History-Aware Framework for Software Change Impact Analysis and Regression Risk Assessment (Java)**

GraphImpact analyses the change between two Git commits of a Java project and answers:

- *Which methods changed?* (method-level diff: added / modified / deleted / affected by field changes)
- *Which methods are affected, and why?* (multi-level reverse dependency traversal with a complete explanation path for every impacted method, including dynamic dispatch through interfaces)
- *How risky is the change?* (transparent, configurable weighted risk model with per-factor explanations)
- *Which tests should run first?* (ranked regression tests with typed evidence: confirmed JaCoCo coverage vs. call-graph vs. heuristics)
- *What does history say?* (change frequency, bug-fix involvement and co-change patterns, kept separate from real dependencies)

The dependency graph lives in Neo4j and is **maintained incrementally** across commits: only changed files and the files whose resolution depends on them are re-analysed, and a built-in checker proves the incremental graph is identical to a full rebuild.

> **About this implementation.** This is a **fresh implementation built from scratch** from the GraphImpact concept and specification. It does not extend or modify an earlier GraphImpact code base; no earlier source code was used.

---

## Contents

| Path | What it is |
|---|---|
| `backend/` | Spring Boot 3.3 service (Java 17+): JGit, JavaParser 3.26 + Symbol Solver, Neo4j Java driver 5 |
| `frontend/` | React 18 + Vite dashboard with Cytoscape.js graph visualisation |
| `sample-repo/shopapp/` | Ready-to-use sample Git repository (ShopApp, 12 commits) |
| `sample-repo/steps/` | Source of the sample history (used by the script and by the tests) |
| `scripts/` | `create-sample-repo.sh`, `run-backend.sh`, `verify.sh`, `per-test-coverage.sh` |
| `docker-compose.yml` | Neo4j 5 Community |
| `docs/ARCHITECTURE.md` | Architecture, algorithms and design decisions |
| `docs/GRAPH_SCHEMA.md` | Neo4j schema and all Cypher queries |
| `docs/API.md` | REST API with request/response examples |
| `docs/RESEARCH.md` | Research contribution, related work, novelty and future work |
| `docs/EVALUATION.md` | Reproducible experimental methodology |
| `docs/VERIFICATION_STATUS.md` | Exactly what was verified when the project was built, and what you must run locally |

---

## 1. Prerequisites

| Tool | Version | Notes |
|---|---|---|
| JDK | 17 or newer (tested target 17; built with 21) | `java -version` |
| Maven | 3.9+ | `mvn -v` |
| Node.js | 18+ (20 or 22 recommended) | `node -v` |
| Git | any recent | used by the sample-repo script |
| Docker + Compose | optional | to run Neo4j; without Docker use the embedded dev Neo4j (step 3b) |

## 2. Create the sample repository

The ZIP already contains the ready-made repository at `sample-repo/shopapp` (12 commits). To recreate it:

```bash
rm -rf sample-repo/shopapp && ./scripts/create-sample-repo.sh     # deterministic history
```

ShopApp is a small order/checkout application with JUnit 5 tests. Its history contains overloaded methods,
interface dispatch (`PaymentGateway`, `DiscountPolicy`, `OrderRepository`), a renamed file, a deleted method,
field changes and five bug-fixing commits. Every commit compiles and its tests pass.

On Windows use Git Bash or WSL for the scripts.

## 3. Start Neo4j

**3a. With Docker (recommended)**

```bash
cp .env.example .env          # then edit NEO4J_PASSWORD (min. 8 characters)
docker compose up -d          # Neo4j Browser: http://localhost:7474
```

**3b. Without Docker** (embedded Neo4j from the test classpath; auth disabled, any password works):

```bash
cd backend && mvn -q exec:java@dev-neo4j          # keep this terminal open
# in the next step use NEO4J_PASSWORD=dev
```

## 4. Run the backend

```bash
./scripts/run-backend.sh       # reads .env, starts http://localhost:8080
# or manually:
cd backend
export NEO4J_PASSWORD=...      # NEO4J_URI and NEO4J_USERNAME default to bolt://localhost:7687 / neo4j
mvn spring-boot:run
```

Check: `curl http://localhost:8080/actuator/health` → `"status":"UP"` (includes Neo4j).
Neo4j credentials are never stored in source code; they come from environment variables (see `application.yml`).

## 5. Run the dashboard

```bash
cd frontend
npm install
npm run dev                    # http://localhost:5173 (proxies /api to :8080)
```

Set `VITE_API_TARGET` if the backend runs elsewhere. `npm run build && npm run preview` serves the production build.

## 6. Use it

1. In the sidebar, **Register a local Git repository** with the absolute path of `sample-repo/shopapp`.
2. Choose a base and target commit (e.g. base *“Introduce pluggable discount policies”*, target *“Fix bug: discount applied twice…”*) and press **Analyse impact**. The first analysis builds the graph; later analyses update it incrementally.
3. Explore the tabs: **Overview** (change summary, risk factors, changed files/methods), **Impact graph** (interactive graph, methods by level, “why is it impacted?” path), **Explanations**, **Tests**, **History** (press *Mine Git history* first for history-aware risk), **Graph updates** (update statistics, *Verify against full rebuild*), **Evaluation** (experiments E1–E3).

The same with `curl`:

```bash
REPO=$(curl -s -X POST localhost:8080/api/repositories -H 'Content-Type: application/json' \
       -d "{\"path\":\"$(pwd)/sample-repo/shopapp\",\"name\":\"shopapp\"}" | sed -E 's/.*"id":"([^"]+)".*/\1/')
curl -s -X POST localhost:8080/api/repositories/$REPO/history/mine -H 'Content-Type: application/json' -d '{}'
curl -s -X POST localhost:8080/api/repositories/$REPO/impact -H 'Content-Type: application/json' \
     -d '{"baseCommit":"HEAD~3","targetCommit":"HEAD~2","maxDepth":8}' | python3 -m json.tool | less
```

Optional, confirmed test traceability with JaCoCo (needs Maven and the sample's network access to Maven Central):

```bash
./scripts/per-test-coverage.sh sample-repo/shopapp /tmp/shop-coverage
curl -s -X POST localhost:8080/api/repositories/$REPO/coverage -H 'Content-Type: application/json' \
     -d '{"path":"/tmp/shop-coverage"}'
```

## 7. Tests

```bash
cd backend && mvn verify       # unit + integration tests; integration tests start an in-process Neo4j (no Docker)
./scripts/verify.sh            # backend tests + frontend build + sample repo
```

To run the integration tests against the Docker Neo4j instead of the embedded one:
`GRAPHIMPACT_TEST_NEO4J_URI=bolt://localhost:7687 GRAPHIMPACT_TEST_NEO4J_PASSWORD=... mvn verify`.

What the tests cover: method identities/overloads, complexity and hashing, symbol-solver resolution (overloads,
constructors, static calls, method references, generic overrides, unresolved calls), Git diffs/renames/errors,
method-level diffs, risk model maths, JaCoCo parsing, bug-fix classification; and, against Neo4j: **incremental
update consistency with a full rebuild at every one of the 12 sample commits**, stale-node removal, dispatch edges,
explainable multi-level paths, test recommendation, history mining, coverage import, the REST API and error handling,
and the evaluation experiments.

## 8. Configuration

All settings are in `backend/src/main/resources/application.yml` under `graphimpact.*` and can be overridden by
environment variables or `--key=value`. Most relevant:

| Setting | Default | Meaning |
|---|---|---|
| `graphimpact.workspace-dir` | `~/.graphimpact/workspace` | snapshot workspace + evaluation CSVs |
| `graphimpact.analysis.language-level` | `JAVA_17` | JavaParser language level (`JAVA_21` etc.) |
| `graphimpact.analysis.extra-classpath-jars` | `[]` | jars added to the symbol solver for library types |
| `graphimpact.incremental.full-rebuild-threshold` | `0.6` | AUTO mode rebuilds fully if more than 60% of files changed |
| `graphimpact.impact.default-max-depth` | `5` | traversal depth |
| `graphimpact.risk.weights.*` / `saturation.*` / thresholds | see file | risk model |
| `graphimpact.risk.module-criticality` | sample values | package globs → criticality |
| `graphimpact.history.bug-fix-pattern` | keyword regex | bug-fix commit heuristic |

## 9. Known limitations (honest list)

- Analysis is static and source-based. Reflection, dependency injection wiring by name, frameworks that call code
  indirectly, lambdas passed through library code and generated sources are not resolved; such calls are recorded
  as *unresolved* (never guessed). Add library jars via `extra-classpath-jars` to improve resolution.
- Impact is method-level along calls and overrides. Data-flow (e.g. a changed return value that is stored and read
  elsewhere) is only approximated by FIELD_DEPENDENCY seeds within the changed class.
- The incremental updater re-resolves changed files plus dependent files (by call edges, textual type references and
  unresolved names). This is a conservative heuristic; correctness is checked empirically with the consistency
  checker rather than proven. AUTO mode falls back to a full rebuild for very large changes.
- Bug-fix detection is a keyword heuristic on commit messages. Co-change uses first-parent history and skips merges
  and commits touching more than 30 methods.
- The risk score is a transparent heuristic, **not** a trained or validated predictor.
- Per-test coverage requires one JaCoCo report per test (script provided); aggregate reports only mark methods as covered.
- Single-module and multi-module Maven/Gradle layouts are both handled via package-derived source roots; build files
  themselves are not analysed.

## 10. Project structure (backend)

```
com.graphimpact
├── api/            REST controllers, request records, RFC 7807 error handling
├── config/         typed configuration, CORS, Neo4j schema initialiser
├── git/            GitAnalysisService (JGit)
├── source/         SourceAnalysisService (parse-only structure, hashes, complexity)
├── resolve/        DependencyResolutionService (JavaParser Symbol Solver)
├── graph/          Neo4jGraphService, CypherQueries, IncrementalGraphUpdateService,
│                   SnapshotWorkspace, GraphConsistencyService
├── impact/         MethodDiffService, ImpactAnalysisService
├── risk/           RiskModel, WeightedHeuristicRiskModel, RiskAssessmentService
├── testrec/        TestRecommendationService, CoverageImportService, JacocoReportParser
├── history/        HistoricalAnalysisService, CommitClassifier
├── eval/           EvaluationService (E1–E3)
├── registry/       RepositoryRegistryService
└── model/          DTOs
```
