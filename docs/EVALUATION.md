# Experimental evaluation methodology

All experiments are implemented in `EvaluationService` and exposed through the API and the dashboard's
**Evaluation** tab. They run on real Git history, use shadow graph namespaces (the main graph is untouched) and
write one CSV per run to `<workspace>/evaluation/`. **No results are reported in this repository**: the tables at the
end are templates to fill with your own measurements.

## Research questions

| RQ | Question | Experiment |
|---|---|---|
| RQ1 | How much faster is incremental graph maintenance than a full rebuild, how much of the graph does it touch, and is the result identical? | E1 |
| RQ2 | How accurately does structural impact analysis predict co-changed methods, and does history help? | E2 |
| RQ3 | How relevant are call-graph-based test recommendations compared with runtime coverage? | E3 |
| RQ4 | Does the risk score separate risky from safe changes? | E4 (protocol only; see below) |
| RQ5 | How do RQ1–RQ3 scale with repository size? | E1–E3 across the dataset |

## Dataset construction (reproducible)

1. **Select projects** (Maven/Gradle, Java 8–21, compiles from source, JUnit tests) in three size bands, e.g.
   small (< 20 KLOC), medium (20–100 KLOC), large (> 100 KLOC). Defects4J subjects (e.g. Apache Commons Lang,
   Commons Math, Joda-Time, Jsoup, Commons CLI) are good candidates because their histories contain many documented
   bug fixes. Include the bundled ShopApp as a sanity check, not as evidence.
2. **Pin everything**: record the clone URL and an exact end commit for each project, the GraphImpact commit, JDK,
   Neo4j version and the full `application.yml`. Clone with full history (`git clone --no-single-branch`).
3. **Choose the window**: the last *N* first-parent commits before the pinned end commit (e.g. N = 200; smaller for
   large projects). Use the same window for E1 and E2.
4. **Classpath** (optional but recommended): add dependency jars (`mvn dependency:copy-dependencies`) to
   `graphimpact.analysis.extra-classpath-jars` to reduce unresolved calls; report the unresolved-call ratio either way.
5. **Coverage for E3**: at the end commit, run `scripts/per-test-coverage.sh <project> <out>` (requires the project to
   use the JaCoCo Maven plugin; add it if needed) and import the directory via `POST /coverage`.
6. **Hardware/runs**: record CPU, RAM, disk; run each experiment 3 times on an otherwise idle machine; report median
   and inter-quartile range. The first full index is a warm-up and is excluded by E1's design.

A minimal driver for one project:

```bash
REPO=$(curl -s -X POST localhost:8080/api/repositories -H 'Content-Type: application/json' \
       -d '{"path":"/data/commons-lang","name":"commons-lang"}' | sed -E 's/.*"id":"([^"]+)".*/\1/')
START=$(git -C /data/commons-lang rev-parse HEAD~200)
curl -s -X POST localhost:8080/api/repositories/$REPO/evaluation/incremental -H 'Content-Type: application/json' \
     -d "{\"fromCommit\":\"$START\",\"toCommit\":\"HEAD\",\"maxSteps\":200,\"checkConsistency\":true}" > e1.json
curl -s -X POST localhost:8080/api/repositories/$REPO/evaluation/impact -H 'Content-Type: application/json' \
     -d '{"toCommit":"HEAD","maxCommits":200,"maxDepth":3}' > e2.json
curl -s -X POST localhost:8080/api/repositories/$REPO/coverage -H 'Content-Type: application/json' \
     -d '{"path":"/data/coverage/commons-lang"}'
curl -s -X POST localhost:8080/api/repositories/$REPO/evaluation/tests -H 'Content-Type: application/json' \
     -d '{"maxMethods":1000,"maxDepth":5}' > e3.json
```

## E1 — incremental update vs. full rebuild

**Procedure.** Index the start commit fully in two shadow namespaces (warm-up). For every later first-parent commit:
apply an `INCREMENTAL` update to namespace A and a `FULL` rebuild to namespace B, then compare A and B element by
element (methods with body hash and lines, classes, files with content hash, CALLS with kinds and lines, OVERRIDES,
EXTENDS/IMPLEMENTS, unresolved calls).

**Columns.** `incrementalMs`, `fullRebuildMs` (includes wiping the namespace), `speedup` = full / incremental,
`filesChanged`, `dependentFiles`, `incNodesChanged` / `incRelationshipsChanged` (Neo4j counters, created + deleted),
`fullNodesWritten` / `fullRelationshipsWritten`, method deltas, `consistent`, `differences`.

**Metrics.** Median and IQR of time and speedup; ratio of touched graph elements; share of consistent steps
(expected 100 %; any difference is a bug or a documented limitation and must be reported); speedup as a function of
changed files and repository size.

## E2 — impact prediction accuracy

**Ground truth (co-change proxy).** For a commit *c*, the production methods that were MODIFIED or DELETED in *c* and
exist in the graph at *c*'s parent. Methods added by *c* are excluded (they cannot be predicted from the parent).
Commits with fewer than 2 or more than 30 such methods, merges and very large commits are skipped.

**Procedure.** Iterate commits oldest → newest. Bring the shadow graph incrementally to parent(*c*). For each changed
method *s* (seed), predict:

- STRUCTURAL: production methods reached from *s* by the reverse BFS (CALLS + OVERRIDES) up to `maxDepth`;
- HISTORICAL: co-change partners of *s* learned **only from commits before *c*** (support ≥ `min-co-change-support`,
  confidence ≥ `history-candidate-min-confidence`);
- COMBINED: union.

Compare with truth(*c*) \ {*s*}: precision = |P∩T|/|P| (undefined for empty P, then excluded from the precision mean),
recall = |P∩T|/|T|. Report macro averages over (commit, seed) samples and F1 of the averages; also report how many
samples had a non-empty prediction.

**Threats.** Co-change is an imperfect proxy: tangled commits add unrelated methods, and real impact that did not
require editing (e.g. callers whose behaviour changed without code change) is counted as a false positive. Report
results per depth (1–5) to show the precision/recall trade-off.

## E3 — test recommendation relevance

**Ground truth.** For each production method with imported per-test coverage, the set of tests whose report covers it.

**Prediction.** Tests reached by the reverse BFS from the method (STATIC_CALL_GRAPH), tests of `<Class>Test`-style
classes (NAMING_CONVENTION), and their union.

**Metrics.** Precision, recall, F1 (macro). Note: coverage measures execution, not semantic relevance; a test that
executes a method incidentally counts as relevant.

**Optional mutation-based check.** For stronger evidence, use PIT (mutation testing) at the end commit: a recommended
test is relevant if it kills a mutant in the changed method. This is not automated in GraphImpact.

## E4 — risk score effectiveness (protocol; not automated)

1. Label commits as *fix-inducing* with SZZ: for each bug-fix commit (keyword heuristic or issue tracker links), blame
   the deleted/modified lines to find the commits that introduced them.
2. For each commit in the window, run the impact analysis **with history mined only up to the commit's parent** (mine
   with `revision = <parent>` in a fresh repository registration) to avoid leakage.
3. Evaluate the score's ability to rank fix-inducing commits: ROC-AUC, precision@k, and the score distribution per
   class; compare with baselines (lines changed, files changed) and, as future work, a learned model.
4. Do not present the heuristic score as a prediction unless E4 supports it.

## Result templates (fill with your measurements)

**E1**

| Project | KLOC | Java files | Steps | Median incremental ms | Median full ms | Median speedup | Touched nodes (inc / full) | Consistent steps |
|---|---|---|---|---|---|---|---|---|
| | | | | | | | | |

**E2** (per depth)

| Project | Depth | Samples | Structural P / R / F1 | Historical P / R / F1 | Combined P / R / F1 |
|---|---|---|---|---|---|
| | | | | | |

**E3**

| Project | Methods | Static P / R | Naming P / R | Union P / R |
|---|---|---|---|---|
| | | | | |

## Threats to validity (summary)

- *Construct*: co-change and coverage are proxies for true impact and relevance; the bug-fix keyword heuristic has
  false positives/negatives.
- *Internal*: unresolved calls (reflection, missing classpath) reduce recall; report the unresolved ratio per project.
  JVM warm-up and caching affect timings (mitigated by warm-up and repeated runs).
- *External*: results on a few Java projects may not generalise to other languages, build systems or domains.
- *Reliability*: all parameters are configuration values; the commit window, versions and CSVs must be published.
