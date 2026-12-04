# Research positioning

**GraphImpact: An Incremental, Explainable and History-Aware Framework for Software Change Impact Analysis and
Regression Risk Assessment**

This document separates what is implemented from what is proposed, states which ideas come from prior work, and
identifies the specific technical differences of this implementation. No experimental result is claimed here: all
claims about effectiveness or performance must come from running the experiments in `EVALUATION.md`.

## 1. Problem

Code-based change impact analysis (CIA) estimates which parts of a program are affected by a change
(Bohner & Arnold, 1996; survey: Li et al., 2013). Practical tools face four recurring issues:

1. **Cost of keeping the dependency model current.** Rebuilding a whole-program model for every commit is wasteful
   when most commits touch a handful of files.
2. **Precision of the model.** Name-based call matching conflates overloads and same-named methods; ignoring dynamic
   dispatch loses impact through interfaces.
3. **Opacity.** An impact set without the reason for each member is hard to trust or review.
4. **Missing context.** Structural dependencies miss evolutionary (logical) coupling; impact sets alone do not tell a
   developer how risky a change is or which tests to run.

## 2. Contributions (implemented)

| # | Contribution | Where |
|---|---|---|
| C1 | **Commit-to-commit incremental maintenance** of a symbol-resolved, method-level dependency graph stored in Neo4j: only changed files and *dependent* files (whose resolution may change) are re-resolved; methods are classified added/modified/moved/unchanged; edges are synchronised by set difference; renames preserve node identity; every update is recorded with measured statistics. An automatic **equivalence check** against a from-scratch rebuild is part of the system and of the test-suite. | `IncrementalGraphUpdateService`, `GraphConsistencyService` |
| C2 | **Accurate method identities and dependencies** with the JavaParser Symbol Solver: overload-exact targets, constructors, `this/super` calls, method references, field-initialiser calls, generic-aware OVERRIDES for dynamic dispatch, explicit recording of unresolved calls (never guessed), stable identities shared by parse-only and resolved analysis. | `DependencyResolutionService`, `MethodIds` |
| C3 | **Explainable multi-level impact propagation**: level-wise reverse BFS over CALLS and OVERRIDES that returns, for every impacted method, the originating change, the direct dependency, the complete path with relation types, call kinds and source lines, the depth, the number of shortest links and a generated rationale; plus field-change seeds and broken-reference detection for deleted methods. | `ImpactAnalysisService`, `MethodDiffService` |
| C4 | **History-aware, transparent risk assessment**: a pluggable `RiskModel` with a weighted heuristic over nine factors (breadth, depth, fan-in, change frequency, bug-fix involvement, complexity, module criticality, test gap, missed co-change), explicit handling of unavailable data, per-factor contributions and a model-independent feature vector. | `risk/*` |
| C5 | **Context-aware, evidence-typed regression test recommendation** combining confirmed per-test JaCoCo coverage, static call paths, changed tests, naming conventions and co-change history, ranked by noisy-OR, always labelled as confirmed vs. heuristic. | `testrec/*` |
| C6 | **History mining kept separate from dependencies**: method-level change sets, bug-fix involvement, co-change with support/confidence on a separate node label, and classification of co-change pairs into structural propagation vs. logical-only coupling. | `HistoricalAnalysisService` |
| C7 | **Reproducible evaluation harness inside the tool**: E1 replays history with incremental updates vs. full rebuilds and checks equality at each step; E2 measures impact-prediction precision/recall against co-change ground truth with the graph placed at each commit's parent and history learned only from earlier commits (no leakage); E3 measures test-selection relevance against per-test coverage. | `EvaluationService` |

## 3. Related work and the exact differences

None of the individual ideas is new. The table states the closest prior work and what this implementation does
differently. "Differs" means *a difference in design*, not a claim of superiority.

| Area | Prior work | Difference in GraphImpact |
|---|---|---|
| CIA foundations | Bohner & Arnold (1996) define CIA; Li et al. (2013) survey code-based CIA techniques. | Applies call-graph-based CIA at method level with explanations; positions itself within the static/dependency-based family surveyed there. |
| Static/dynamic CIA | PathImpact (Law & Rothermel, ICSE 2003) uses execution traces; Chianti (Ren et al., OOPSLA 2004) decomposes edits into atomic changes and maps them to affected tests via call graphs. | Static, symbol-resolved call graph plus OVERRIDES; optional runtime confirmation only through imported coverage. No atomic-change calculus: changes are method-level (+ field dependencies). |
| Evolutionary coupling | ROSE (Zimmermann et al., ICSE 2004 / TSE 2005) mines association rules "programmers who changed these functions also changed…". | Uses the same support/confidence idea, but stores it on a separate `HistoricalMethod` layer, never as a dependency, and classifies each frequent pair by whether a dependency path connects it in the current graph. |
| Combined CIA | Gethers et al. (ICSE 2012) adaptively combine information retrieval, dynamic analysis and mining of past commits, starting from a change request. | Starts from a concrete commit pair instead of a change request; combines static resolution with history; evaluates structural, historical and combined predictions separately with a leakage-free replay. No IR component. |
| Graph databases for code | jQAssistant scans software artifacts (byte code, Maven, Git history, …) into Neo4j for rule checking and exploration. | Purpose-built for impact analysis: method identities stable across commits, resolved CALLS/OVERRIDES at source level, commit-to-commit incremental maintenance with an equivalence checker, and analyses (impact, risk, tests) on top. We did not find documented per-commit incremental maintenance of a resolved method call graph in jQAssistant's materials; this should be re-checked against its current documentation before publication. |
| Incremental analysis | Reviser (Arzt & Bodden, ICSE 2014) incrementally updates IFDS/IDE data-flow results, reporting large savings over full recomputation. | Much simpler problem (call/override graph, not data-flow facts) at file granularity, with dependent-file re-resolution, persisted in a graph DB, driven directly by Git diffs, and validated by element-wise comparison with a full rebuild. |
| Regression test selection | Safe RTS (Rothermel & Harrold, 1997); dynamic RTS such as Ekstazi (Gligoric et al., ISSTA 2015); static RTS study STARTS (Legunsen et al., FSE 2016): class-level static RTS comparable to Ekstazi, method-level static RTS performed poorly. | Recommends and **ranks** tests with typed evidence instead of selecting a safe subset; method-level static evidence is complemented by coverage and heuristics and explicitly labelled. Given Legunsen et al.'s findings, the method-level static evidence should be expected to be unsafe in some cases; E3 measures this against coverage. GraphImpact is **not** a safe RTS technique. |
| Defect-prone changes | SZZ (Śliwerski, Zimmermann & Zeller, MSR 2005) identifies fix-inducing changes; just-in-time defect prediction (Kamei et al., TSE 2013) learns risk from change metrics. | Uses only a keyword heuristic for bug-fix commits and a transparent, non-learned weighted score; exposes a feature vector so a JIT-style learned model can be plugged in later. The heuristic score is not a prediction. |

## 4. Claimed novelty (to be validated)

The defensible novelty is the **integration**, evaluated end-to-end:

> A single, operational pipeline that (i) maintains a symbol-resolved method-level dependency graph incrementally
> per Git commit with a built-in equivalence check against full rebuilds, (ii) produces path-level explanations that
> include dynamic dispatch, (iii) keeps evolutionary coupling as a separate, explicitly labelled evidence layer that
> feeds risk and test ranking, and (iv) ships with a leakage-free history-replay evaluation that reuses the
> incremental graph to place the code base at each historical commit cheaply.

What must be shown experimentally before claiming improvements:

- E1: incremental update time and graph churn vs. full rebuild, and 100 % equivalence across replayed histories.
- E2: precision/recall of structural vs. historical vs. combined impact prediction on several projects.
- E3: relevance of call-graph test evidence vs. coverage ground truth.

## 5. Proposed future work (not implemented)

- Learned risk model (logistic regression / gradient boosting) trained on SZZ-labelled fix-inducing commits, plugged in
  as a `RiskModel`; compare against the heuristic with AUC and calibration (RQ4 in EVALUATION.md).
- Statement-level slicing or data-flow propagation (return values, field writes) to refine impact sets.
- Bytecode-level resolution (e.g. with build-classpath jars resolved automatically from Maven/Gradle).
- Reflection/DI-aware edges (Spring bean wiring) as a separate, labelled edge type.
- Parallel resolution of independent files; persistent symbol-solver caches across updates.
- Dynamic RTS integration (Ekstazi-like file dependencies) for safe selection.
- Information-retrieval seeds from issue text (Gethers et al.-style) for change-request-level analysis.

## 6. References

- S. Bohner and R. Arnold. *Software Change Impact Analysis.* IEEE Computer Society Press, 1996.
- B. Li, X. Sun, H. Leung, S. Zhang. A survey of code-based change impact analysis techniques. *Software Testing,
  Verification and Reliability* 23(8):613–646, 2013. doi:10.1002/stvr.1475
- J. Law and G. Rothermel. Whole program path-based dynamic impact analysis. ICSE 2003.
- X. Ren, F. Shah, F. Tip, B. Ryder, O. Chesley. Chianti: a tool for change impact analysis of Java programs. OOPSLA 2004.
- T. Zimmermann, P. Weißgerber, S. Diehl, A. Zeller. Mining version histories to guide software changes. ICSE 2004,
  pp. 563–572, doi:10.1109/ICSE.2004.1317478; extended in IEEE TSE 31(6):429–445, 2005, doi:10.1109/TSE.2005.72
- M. Gethers, B. Dit, H. Kagdi, D. Poshyvanyk. Integrated impact analysis for managing software changes. ICSE 2012,
  pp. 430–440, doi:10.1109/ICSE.2012.6227172
- S. Arzt and E. Bodden. Reviser: efficiently updating IDE-/IFDS-based data-flow analyses in response to incremental
  program changes. ICSE 2014, pp. 288–298, doi:10.1145/2568225.2568243
- G. Rothermel and M. J. Harrold. A safe, efficient regression test selection technique. ACM TOSEM 6(2), 1997.
- M. Gligoric, L. Eloussi, D. Marinov. Practical regression test selection with dynamic file dependencies. ISSTA 2015.
- O. Legunsen, F. Hariri, A. Shi, Y. Lu, L. Zhang, D. Marinov. An extensive study of static regression test selection
  in modern software evolution. FSE 2016, pp. 583–594, doi:10.1145/2950290.2950361
- J. Śliwerski, T. Zimmermann, A. Zeller. When do changes induce fixes? MSR 2005.
- Y. Kamei, E. Shihab, B. Adams, A. E. Hassan, A. Mockus, A. Sinha, N. Ubayashi. A large-scale empirical study of
  just-in-time quality assurance. IEEE TSE 39(6), 2013.
- jQAssistant project, https://jqassistant.org and https://github.com/jQAssistant
