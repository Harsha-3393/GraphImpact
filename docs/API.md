# GraphImpact REST API

Base URL: `http://localhost:8080/api`. JSON in, JSON out. Errors are RFC 7807 problem details:

```json
{ "type": "about:blank", "title": "InvalidRepository", "status": 400,
  "detail": "Not a Git repository: /tmp/not-a-repo", "instance": "/api/repositories" }
```

| Status | When |
|---|---|
| 400 | validation failure, invalid repository path, bad request (e.g. base = target) |
| 404 | unknown repository id or analysis id |
| 422 | Git error (unknown revision, unreadable object) |
| 500 | unexpected analysis / Neo4j error |

> **About the examples.** Response bodies below show the real response *structure* with values of the kind the
> bundled sample repository produces. They are abbreviated (`…`) and illustrative, not recorded measurements; run the
> requests against your own instance to obtain actual values.

## Endpoint overview

| Method | Path | Purpose |
|---|---|---|
| POST | `/repositories` | Register a local Git repository |
| GET | `/repositories` | List registered repositories |
| GET | `/repositories/{id}` | Repository + index state |
| DELETE | `/repositories/{id}` | Remove repository and all its graphs (the Git repository is not touched) |
| GET | `/repositories/{id}/commits?from=HEAD&limit=100` | Commit list (newest first) |
| GET | `/repositories/{id}/branches` | Local branches |
| POST | `/repositories/{id}/index` | Build/update the dependency graph to a commit |
| GET | `/repositories/{id}/graph/stats` | Node/relationship counts, unresolved calls, update history |
| POST | `/repositories/{id}/graph/verify?keepShadow=false` | Compare the graph with a full rebuild |
| GET | `/repositories/{id}/methods?q=&limit=25` | Search methods |
| GET | `/repositories/{id}/method-diff?base=&target=` | Method-level diff only |
| POST | `/repositories/{id}/impact` | Full explainable impact analysis |
| GET | `/analyses/{analysisId}` | Re-fetch one of the last 20 analyses |
| POST | `/repositories/{id}/history/mine` | Mine Git history (incremental) |
| GET | `/repositories/{id}/history?limit=15` | History summary and propagation patterns |
| POST | `/repositories/{id}/coverage` | Import JaCoCo XML coverage |
| GET | `/risk/model` | Active risk model, weights, thresholds |
| POST | `/repositories/{id}/evaluation/incremental` | Experiment E1 |
| POST | `/repositories/{id}/evaluation/impact` | Experiment E2 |
| POST | `/repositories/{id}/evaluation/tests` | Experiment E3 |
| GET | `/actuator/health` (no `/api` prefix) | Health incl. Neo4j connectivity |

---

## Register a repository

`POST /api/repositories`

```json
{ "path": "/home/me/graphimpact/sample-repo/shopapp", "name": "shopapp" }
```

`201 Created`

```json
{ "id": "shopapp-3f9c2a1b", "name": "shopapp", "path": "/home/me/graphimpact/sample-repo/shopapp", "createdAt": 1763280000000 }
```

The id is derived from the name and a hash of the canonical path, so registering the same path again is idempotent.

## Build / update the graph

`POST /api/repositories/{id}/index`

```json
{ "commit": "HEAD", "mode": "AUTO" }
```

`mode`: `AUTO` (incremental when possible), `INCREMENTAL`, `FULL`. Response = `GraphUpdateReport`:

```json
{
  "namespace": "shopapp-3f9c2a1b",
  "fromCommit": "c9e2b90c…", "toCommit": "58ebd95c…",
  "requestedMode": "AUTO", "effectiveMode": "INCREMENTAL", "fallbackReason": null,
  "totalJavaFiles": 22,
  "filesAdded": 0, "filesModified": 2, "filesDeleted": 0, "filesRenamed": 0,
  "filesReanalysed": 2, "dependentFilesReanalysed": 6,
  "dependentFiles": ["src/main/java/com/shop/Application.java", "…"],
  "methodsAdded": 0, "methodsModified": 2, "methodsMoved": 0, "methodsRemoved": 0,
  "methodsUnchangedInReanalysedFiles": 6,
  "callsAdded": 1, "callsRemoved": 0, "callsUpdated": 1, "callsToUnknownTargets": 0,
  "overridesAdded": 0, "overridesRemoved": 0, "typeRelationsAdded": 0, "typeRelationsRemoved": 0,
  "nodesCreated": 1, "nodesDeleted": 0, "relationshipsCreated": 2, "relationshipsDeleted": 1, "propertiesSet": 52,
  "unresolvedCalls": 31, "unresolvedProjectCandidates": 0, "externalCalls": 18,
  "parseProblems": [], "unresolvedSupertypes": [],
  "timingsMs": { "gitDiff": 9, "snapshot": 4, "dependents": 30, "deleteAndKnowledge": 12, "resolve": 140, "write": 61, "total": 270 },
  "graphTotals": { "node:Method": 74, "node:Test": 14, "rel:CALLS": 120, "…": 0 },
  "timestamp": 1763280123456
}
```

## Impact analysis

`POST /api/repositories/{id}/impact`

```json
{ "baseCommit": "HEAD~3", "targetCommit": "HEAD~2", "maxDepth": 8 }
```

Response (`ImpactAnalysisResponse`, abbreviated):

```json
{
  "analysisId": "8d6c…",
  "repositoryId": "shopapp-3f9c2a1b",
  "base":   { "sha": "9b548e5a…", "shortSha": "9b548e5a", "message": "Introduce pluggable discount policies", "author": "…", "timeEpochSeconds": 1767936000, "parents": ["…"] },
  "target": { "sha": "c9e2b90c…", "shortSha": "c9e2b90c", "message": "Fix bug: discount applied twice for large orders", "…": "…" },
  "maxDepth": 8,
  "changeSummary": {
    "filesChanged": 2, "javaFilesAdded": 0, "javaFilesModified": 2, "javaFilesDeleted": 0, "javaFilesRenamed": 0,
    "methodsAdded": 1, "methodsModified": 1, "methodsDeleted": 0, "methodsAffectedByFieldChanges": 0,
    "traversalSeeds": 1, "impactedMethods": 7, "impactedEntryPoints": 2, "maxImpactDepth": 7,
    "testsReachedByCallGraph": 6, "recommendedTests": 9, "historicalCandidates": 0
  },
  "changedFiles": [
    { "changeType": "MODIFIED", "oldPath": "src/main/java/com/shop/discount/SeasonalDiscountPolicy.java",
      "newPath": "src/main/java/com/shop/discount/SeasonalDiscountPolicy.java", "testFile": false,
      "methodsAdded": 0, "methodsModified": 1, "methodsDeleted": 0, "changedMembers": [], "parseProblems": [] }
  ],
  "changedMethods": [
    { "id": "com.shop.discount.SeasonalDiscountPolicy#apply(Order,double)", "label": "SeasonalDiscountPolicy.apply(Order,double)",
      "changeType": "MODIFIED", "classFqn": "com.shop.discount.SeasonalDiscountPolicy",
      "filePath": "src/main/java/com/shop/discount/SeasonalDiscountPolicy.java", "startLine": 9, "endLine": 16,
      "complexity": 3, "testMethod": false, "detail": "Method body or declaration changed", "relatedId": null }
  ],
  "impactedMethods": [
    {
      "id": "com.shop.discount.DiscountPolicy#apply(Order,double)", "label": "DiscountPolicy.apply(Order,double)",
      "level": 1, "changedMethodId": "com.shop.discount.SeasonalDiscountPolicy#apply(Order,double)",
      "changedMethodChangeType": "MODIFIED",
      "directDependencyId": "com.shop.discount.SeasonalDiscountPolicy#apply(Order,double)",
      "relationType": "DYNAMIC_DISPATCH",
      "path": [
        { "methodId": "com.shop.discount.SeasonalDiscountPolicy#apply(Order,double)", "label": "SeasonalDiscountPolicy.apply(Order,double)", "relationToPrevious": null, "callKinds": [], "lines": [] },
        { "methodId": "com.shop.discount.DiscountPolicy#apply(Order,double)", "label": "DiscountPolicy.apply(Order,double)", "relationToPrevious": "DYNAMIC_DISPATCH", "callKinds": ["DYNAMIC_DISPATCH"], "lines": [] }
      ],
      "reason": "DiscountPolicy.apply(Order,double) is the supertype declaration that SeasonalDiscountPolicy.apply(Order,double) overrides/implements; calls made through it may dispatch to the changed implementation at runtime.",
      "reachedFromChanges": ["com.shop.discount.SeasonalDiscountPolicy#apply(Order,double)"], "shortestPathCount": 1,
      "entryPoint": false, "fanIn": 1, "complexity": 1, "historicalChangeCount": 1, "historicalBugFixCount": 0,
      "coveredByTests": false, "priorityScore": 0.427, "…": "…"
    },
    {
      "id": "com.shop.web.CheckoutController#checkout(String,List)", "level": 6,
      "path": [ "SeasonalDiscountPolicy.apply(Order,double)", "DiscountPolicy.apply(Order,double)", "PaymentService.calculateTotal(Order)",
                "PaymentService.processPayment(Order,String)", "PaymentService.processPayment(Order)",
                "OrderService.createOrder(String,List)", "CheckoutController.checkout(String,List)" ],
      "reason": "CheckoutController.checkout(String,List) is transitively impacted at depth 6: it invokes OrderService.createOrder(String,List) at line(s) 23, which is impacted via … It is a public entry point, so the change may be externally visible.",
      "…": "…"
    }
  ],
  "impactedByLevel": { "1": ["com.shop.discount.DiscountPolicy#apply(Order,double)"], "2": ["com.shop.payment.PaymentService#calculateTotal(Order)"], "…": [] },
  "brokenReferences": [],
  "historicalCandidates": [],
  "risk": {
    "model": "weighted-heuristic-v1", "score": 41.2, "category": "MEDIUM",
    "factors": [
      { "name": "IMPACT_BREADTH", "rawValue": 7, "normalizedValue": 0.529, "weight": 0.18, "effectiveWeight": 0.2,
        "contribution": 10.6, "available": true, "explanation": "7 production method(s) depend directly or transitively on the change" },
      { "name": "CHANGE_FREQUENCY", "rawValue": 0, "normalizedValue": 0, "weight": 0.1, "effectiveWeight": 0, "contribution": 0,
        "available": false, "explanation": "History not mined: run history mining to enable" },
      "…"
    ],
    "topDrivers": ["PROPAGATION_DEPTH (+…)", "IMPACT_BREADTH (+…)", "…"],
    "explanation": "Score 41.2/100 (MEDIUM) from a transparent weighted heuristic over 6 available factor(s). … This is a rule-based estimate, not a learned prediction."
  },
  "testRecommendations": [
    { "priority": 1, "testId": "com.shop.discount.SeasonalDiscountPolicyTest#discountIsAppliedOnlyOnce()",
      "label": "SeasonalDiscountPolicyTest.discountIsAppliedOnlyOnce()", "score": 0.988, "category": "STATIC_CALL_GRAPH",
      "relatedChangedMethods": ["com.shop.discount.SeasonalDiscountPolicy#apply(Order,double)"],
      "evidence": [
        { "type": "STATIC_CALL_PATH", "confirmed": false, "score": 0.9, "targetMethodId": "…#apply(Order,double)", "description": "Directly calls the changed method SeasonalDiscountPolicy.apply(Order,double)" },
        { "type": "CHANGED_TEST", "confirmed": false, "score": 0.8, "…": "…" },
        { "type": "NAMING_CONVENTION", "confirmed": false, "score": 0.4, "…": "…" }
      ],
      "explanation": "Statically linked through the resolved call graph (not runtime-confirmed). Strongest evidence: …" }
  ],
  "graphUpdate": { "effectiveMode": "INCREMENTAL", "…": "…" },
  "graph": { "nodes": [ { "id": "shopapp-3f9c2a1b::com.shop…", "label": "…", "classFqn": "…", "role": "CHANGED", "level": 0, "changeType": "MODIFIED" } ],
             "edges": [ { "source": "…", "target": "…", "relation": "CALLS" } ], "truncated": false },
  "timingsMs": { "graphUpdate": 270, "methodDiff": 35, "traversal": 40, "testRecommendation": 25, "risk": 6, "total": 420 },
  "truncated": false,
  "notes": ["History has not been mined for this repository: history-based risk factors and candidates are unavailable"]
}
```

## History

`POST /api/repositories/{id}/history/mine` — body optional: `{ "revision": "HEAD", "maxCommits": 500 }`

```json
{ "commitsVisited": 12, "commitsMined": 12, "alreadyMined": 0, "mergeCommitsSkipped": 0, "largeCommitsSkipped": 0,
  "bugFixCommits": 5, "methodChangesRecorded": 108, "coChangePairs": 14, "durationMs": 640 }
```

`GET /api/repositories/{id}/history?limit=15` returns `overview`, `historyAvailable`, `frequentlyChangedMethods`,
`bugFixMethods`, `hotspotClasses`, `hotspotPackages`, `coChangePatterns` (each with `support`, `confidenceAB`,
`confidenceBA`, `relation` = STRUCTURAL_PROPAGATION | LOGICAL_COUPLING_ONLY | NOT_IN_CURRENT_GRAPH, `callDistance`,
`dependencyPath`, `explanation`) and `recentCommits`.

## Coverage

`POST /api/repositories/{id}/coverage`

```json
{ "path": "/tmp/shop-coverage", "aggregate": false, "replace": true }
```

`path` is a directory of per-test JaCoCo XML reports named `<test class FQN>.xml` or `<test class FQN>#<method>.xml`
(see `scripts/per-test-coverage.sh`), or a single aggregate report with `"aggregate": true`.

```json
{ "mode": "PER_TEST", "reportsRead": 5, "testsMatched": 5, "unmatchedTests": [], "coveredMethodsMatched": 61,
  "coveredMethodsUnmatched": 0, "relationshipsWritten": 140, "methodsFlaggedCovered": 38 }
```

## Graph statistics and verification

`GET /api/repositories/{id}/graph/stats` → `{ indexState, counts, unresolved: {unresolved, candidates}, recentUpdates: [...] }`

`POST /api/repositories/{id}/graph/verify`

```json
{ "commit": "607b07ac…", "consistent": true, "fullRebuildMs": 900,
  "counts": { "methods": [74,74,0,0], "classes": [22,22,0,0], "files": [20,20,0,0], "calls": [120,120,0,0],
              "overrides": [7,7,0,0], "typeRelations": [5,5,0,0], "unresolved": [31,31,0,0] },
  "onlyInIncremental": [], "onlyInFull": [] }
```

`counts[x] = [incremental, full, onlyInIncremental, onlyInFull]`.

## Evaluation

```http
POST /api/repositories/{id}/evaluation/incremental
{ "fromCommit": "<sha>", "toCommit": "HEAD", "maxSteps": 50, "checkConsistency": true }

POST /api/repositories/{id}/evaluation/impact
{ "toCommit": "HEAD", "maxCommits": 200, "maxDepth": 3 }

POST /api/repositories/{id}/evaluation/tests
{ "maxMethods": 500, "maxDepth": 5 }
```

Each returns `{ experiment, repository, summary, rows: [...], csvFile }`; the CSV is written to
`<workspace>/evaluation/`. See EVALUATION.md for the meaning of every column.
