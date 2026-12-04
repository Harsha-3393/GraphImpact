# Verification status

This project was built in a sandbox whose network policy **blocked Maven Central** (`repo.maven.apache.org` returned
HTTP 403) and which had **no Docker daemon**. Spring Boot, the Neo4j Java driver, the Neo4j test harness and the
JavaParser Symbol Solver therefore could not be downloaded there, so `mvn verify` could not run in that environment.
This file states exactly what was checked and what you need to run on your machine.

## Verified during the build

| Check | How | Result |
|---|---|---|
| All backend main code type-checks | `javac` against the **real** JavaParser (core 3.17) and JGit (5.13) jars, plus thin signature stubs for Spring, Neo4j driver, symbol-solver constructors and Jakarta Validation | compiles, 0 errors |
| All test code type-checks | same, plus stubs for JUnit 5, Spring Test/MockMvc and Neo4j harness | compiles, 0 errors |
| Unit tests that need no blocked library | executed with real JGit + JavaParser (23 tests: TypeNames, SourceAnalysis, MethodDiff incl. a real sample-repo commit, RiskModel, JaCoCo parser, bug-fix classifier, source roots, GitAnalysis incl. rename detection and error handling) | **23 passed, 0 failed** |
| Git + method-diff + bug-fix pipeline over the whole sample history | ran the real services over all 12 commits | correct ADDED/MODIFIED/DELETED/FIELD_DEPENDENCY sets, rename detected, signature changes linked, 5 bug-fix commits |
| Sample repository | `scripts/create-sample-repo.sh`; every one of the 12 commits compiled with `javac` and its tests executed | all commits compile; 8 → 14 tests, all passing |
| Frontend | `npm install && npm run build` (Vite 5, React 18, Cytoscape) | builds successfully |
| Frontend ↔ backend contract | every field read by the dashboard checked against the backend DTOs / Cypher result keys | consistent |

A real-world issue found and fixed this way: JGit fails with `Invalid value: gpg.format=ssh` when the user's global Git
config uses SSH commit signing; the test sample builder now pins repository-local settings.

## Not verified during the build (run these locally)

| What | Why it could not run | Command |
|---|---|---|
| Maven build with the real Spring Boot 3.3.5 / JavaParser 3.26.2 / JGit 6.10 dependency versions | Maven Central blocked | `cd backend && mvn -B verify` |
| `DependencyResolutionServiceTest` (symbol solver) | symbol-solver jar unavailable | included in `mvn verify` |
| All integration tests (`*IT`): incremental-vs-full consistency at every sample commit, explainable paths, dynamic dispatch, history, coverage, REST API, evaluation | needs Spring Boot + Neo4j | included in `mvn verify` (in-process Neo4j, no Docker) |
| Running the backend against Neo4j and using the dashboard end-to-end | needs Neo4j + Spring Boot | README steps 3–6 |

The API calls whose exact signatures differ between the jars available in the sandbox and the versions in `pom.xml`
were written to compile against both (for example `toAst()` is read through `Optional<?>`, `ClassOrInterfaceType.resolve()`
is assigned to `ResolvedType`, and the language level is configured by name). If `mvn verify` reports a compilation
error or a failing test on your machine, the message will point at the exact line; the most likely areas are the
symbol-solver calls in `DependencyResolutionService` and dependency alignment between `neo4j-harness` and Spring
Boot's managed versions. Fallback for the latter: run the integration tests against the Docker Neo4j with
`GRAPHIMPACT_TEST_NEO4J_URI=bolt://localhost:7687 GRAPHIMPACT_TEST_NEO4J_PASSWORD=<pwd> mvn verify` and, if needed,
remove the `neo4j-harness` dependency and `devtools/DevNeo4jServer.java`.

## No fabricated results

No experimental numbers appear anywhere in this repository. API documentation examples are labelled as illustrative
structure. All evaluation results must come from running E1–E3 (`docs/EVALUATION.md`).
