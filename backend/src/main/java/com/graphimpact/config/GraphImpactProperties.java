package com.graphimpact.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * All tunable parameters of GraphImpact, bound from the {@code graphimpact.*} namespace.
 * Defaults are chosen so the application works out of the box; every value can be overridden
 * in application.yml, environment variables or command line arguments.
 */
@ConfigurationProperties(prefix = "graphimpact")
public class GraphImpactProperties {

    /** Directory where per-repository source snapshots are materialised. */
    private String workspaceDir = System.getProperty("user.home") + "/.graphimpact/workspace";
    /** Neo4j database name (null/blank = server default). */
    private String database = "";
    private final Analysis analysis = new Analysis();
    private final Incremental incremental = new Incremental();
    private final Impact impact = new Impact();
    private final History history = new History();
    private final Risk risk = new Risk();
    private final Tests tests = new Tests();
    private final Cors cors = new Cors();

    public String getWorkspaceDir() { return workspaceDir; }
    public void setWorkspaceDir(String workspaceDir) { this.workspaceDir = workspaceDir; }
    public String getDatabase() { return database; }
    public void setDatabase(String database) { this.database = database; }
    public Analysis getAnalysis() { return analysis; }
    public Incremental getIncremental() { return incremental; }
    public Impact getImpact() { return impact; }
    public History getHistory() { return history; }
    public Risk getRisk() { return risk; }
    public Tests getTests() { return tests; }
    public Cors getCors() { return cors; }

    public static class Analysis {
        /** JavaParser language level name, e.g. JAVA_17, JAVA_21. */
        private String languageLevel = "JAVA_17";
        /** Optional jar files added to the symbol solver (improves resolution of library types). */
        private List<String> extraClasspathJars = new ArrayList<>();
        /** Annotations (simple names) that mark a test method. */
        private List<String> testAnnotations = new ArrayList<>(List.of("Test", "ParameterizedTest", "RepeatedTest", "TestFactory", "TestTemplate"));
        /** Annotations (simple names) that mark a public entry point (class or method level). */
        private List<String> entryPointAnnotations = new ArrayList<>(List.of("RestController", "Controller", "RequestMapping",
                "GetMapping", "PostMapping", "PutMapping", "DeleteMapping", "PatchMapping", "Path", "WebServlet", "Scheduled", "KafkaListener"));
        /** Class name suffixes treated as entry points (e.g. *Controller). */
        private List<String> entryPointClassSuffixes = new ArrayList<>(List.of("Controller", "Resource", "Endpoint"));

        public String getLanguageLevel() { return languageLevel; }
        public void setLanguageLevel(String languageLevel) { this.languageLevel = languageLevel; }
        public List<String> getExtraClasspathJars() { return extraClasspathJars; }
        public void setExtraClasspathJars(List<String> v) { this.extraClasspathJars = v; }
        public List<String> getTestAnnotations() { return testAnnotations; }
        public void setTestAnnotations(List<String> v) { this.testAnnotations = v; }
        public List<String> getEntryPointAnnotations() { return entryPointAnnotations; }
        public void setEntryPointAnnotations(List<String> v) { this.entryPointAnnotations = v; }
        public List<String> getEntryPointClassSuffixes() { return entryPointClassSuffixes; }
        public void setEntryPointClassSuffixes(List<String> v) { this.entryPointClassSuffixes = v; }
    }

    public static class Incremental {
        /**
         * In AUTO mode, if more than this fraction of the indexed Java files changed, a full rebuild is
         * performed instead of an incremental update (it is cheaper and avoids dependent-file fan-out).
         */
        private double fullRebuildThreshold = 0.6;
        /** Batch size for UNWIND writes. */
        private int writeBatchSize = 1000;

        public double getFullRebuildThreshold() { return fullRebuildThreshold; }
        public void setFullRebuildThreshold(double v) { this.fullRebuildThreshold = v; }
        public int getWriteBatchSize() { return writeBatchSize; }
        public void setWriteBatchSize(int v) { this.writeBatchSize = v; }
    }

    public static class Impact {
        private int defaultMaxDepth = 5;
        private int maxImpactedMethods = 5000;
        /** Maximum nodes returned in the visualisation subgraph. */
        private int maxVisualNodes = 250;
        /** Minimum co-change confidence for history-suggested candidates. */
        private double historyCandidateMinConfidence = 0.3;
        private int historyCandidateMinSupport = 2;

        public int getDefaultMaxDepth() { return defaultMaxDepth; }
        public void setDefaultMaxDepth(int v) { this.defaultMaxDepth = v; }
        public int getMaxImpactedMethods() { return maxImpactedMethods; }
        public void setMaxImpactedMethods(int v) { this.maxImpactedMethods = v; }
        public int getMaxVisualNodes() { return maxVisualNodes; }
        public void setMaxVisualNodes(int v) { this.maxVisualNodes = v; }
        public double getHistoryCandidateMinConfidence() { return historyCandidateMinConfidence; }
        public void setHistoryCandidateMinConfidence(double v) { this.historyCandidateMinConfidence = v; }
        public int getHistoryCandidateMinSupport() { return historyCandidateMinSupport; }
        public void setHistoryCandidateMinSupport(int v) { this.historyCandidateMinSupport = v; }
    }

    public static class History {
        private int defaultMaxCommits = 500;
        /** Regex (case-insensitive) identifying bug-fixing commits from the commit message. */
        private String bugFixPattern = "\\b(fix(e[sd])?|bug|defect|fault|patch(ed)?|hotfix|resolve[sd]?\\s+#\\d+|issue\\s*#?\\d+)\\b";
        /** Commits touching more methods than this are ignored for co-change mining (bulk refactorings). */
        private int maxMethodsPerCommitForCoChange = 30;
        /** Commits touching more Java files than this are recorded but not analysed method-by-method. */
        private int maxFilesPerCommit = 200;
        private int minCoChangeSupport = 2;
        private boolean skipMergeCommits = true;

        public int getDefaultMaxCommits() { return defaultMaxCommits; }
        public void setDefaultMaxCommits(int v) { this.defaultMaxCommits = v; }
        public String getBugFixPattern() { return bugFixPattern; }
        public void setBugFixPattern(String v) { this.bugFixPattern = v; }
        public int getMaxMethodsPerCommitForCoChange() { return maxMethodsPerCommitForCoChange; }
        public void setMaxMethodsPerCommitForCoChange(int v) { this.maxMethodsPerCommitForCoChange = v; }
        public int getMaxFilesPerCommit() { return maxFilesPerCommit; }
        public void setMaxFilesPerCommit(int v) { this.maxFilesPerCommit = v; }
        public int getMinCoChangeSupport() { return minCoChangeSupport; }
        public void setMinCoChangeSupport(int v) { this.minCoChangeSupport = v; }
        public boolean isSkipMergeCommits() { return skipMergeCommits; }
        public void setSkipMergeCommits(boolean v) { this.skipMergeCommits = v; }
    }

    public static class Risk {
        /** Name of the active risk model. Only "weighted-heuristic" is implemented. */
        private String model = "weighted-heuristic";
        /** Factor weights (relative; normalised over available factors). */
        private Map<String, Double> weights = new LinkedHashMap<>(Map.of(
                "IMPACT_BREADTH", 0.18, "PROPAGATION_DEPTH", 0.10, "FAN_IN", 0.12,
                "CHANGE_FREQUENCY", 0.10, "BUG_FIX_HISTORY", 0.14, "COMPLEXITY", 0.10,
                "CRITICALITY", 0.10, "TEST_GAP", 0.12, "MISSED_CO_CHANGE", 0.04));
        /** Saturation points used to normalise raw factor values into [0,1]. */
        private Map<String, Double> saturation = new LinkedHashMap<>(Map.of(
                "IMPACT_BREADTH", 50.0, "PROPAGATION_DEPTH", 5.0, "FAN_IN", 20.0,
                "CHANGE_FREQUENCY", 10.0, "BUG_FIX_HISTORY", 3.0, "COMPLEXITY", 15.0));
        /** Upper bounds (exclusive, score 0..100) for LOW, MEDIUM, HIGH. Above HIGH = CRITICAL. */
        private double lowThreshold = 25;
        private double mediumThreshold = 50;
        private double highThreshold = 75;
        /** Package glob (e.g. com.shop.payment.*) to criticality in [0,1]. */
        private Map<String, Double> moduleCriticality = new LinkedHashMap<>();
        /** Criticality assigned when an entry point (controller, main, endpoint) is impacted. */
        private double entryPointCriticality = 0.6;
        private double defaultCriticality = 0.2;

        public String getModel() { return model; }
        public void setModel(String model) { this.model = model; }
        public Map<String, Double> getWeights() { return weights; }
        public void setWeights(Map<String, Double> weights) { this.weights = weights; }
        public Map<String, Double> getSaturation() { return saturation; }
        public void setSaturation(Map<String, Double> saturation) { this.saturation = saturation; }
        public double getLowThreshold() { return lowThreshold; }
        public void setLowThreshold(double v) { this.lowThreshold = v; }
        public double getMediumThreshold() { return mediumThreshold; }
        public void setMediumThreshold(double v) { this.mediumThreshold = v; }
        public double getHighThreshold() { return highThreshold; }
        public void setHighThreshold(double v) { this.highThreshold = v; }
        public Map<String, Double> getModuleCriticality() { return moduleCriticality; }
        public void setModuleCriticality(Map<String, Double> v) { this.moduleCriticality = v; }
        public double getEntryPointCriticality() { return entryPointCriticality; }
        public void setEntryPointCriticality(double v) { this.entryPointCriticality = v; }
        public double getDefaultCriticality() { return defaultCriticality; }
        public void setDefaultCriticality(double v) { this.defaultCriticality = v; }
    }

    public static class Tests {
        private int maxRecommendations = 50;
        private double coverageWeight = 1.0;
        private double staticCallWeight = 0.9;
        private double namingWeight = 0.4;
        private double coChangeWeight = 0.5;

        public int getMaxRecommendations() { return maxRecommendations; }
        public void setMaxRecommendations(int v) { this.maxRecommendations = v; }
        public double getCoverageWeight() { return coverageWeight; }
        public void setCoverageWeight(double v) { this.coverageWeight = v; }
        public double getStaticCallWeight() { return staticCallWeight; }
        public void setStaticCallWeight(double v) { this.staticCallWeight = v; }
        public double getNamingWeight() { return namingWeight; }
        public void setNamingWeight(double v) { this.namingWeight = v; }
        public double getCoChangeWeight() { return coChangeWeight; }
        public void setCoChangeWeight(double v) { this.coChangeWeight = v; }
    }

    public static class Cors {
        private List<String> allowedOrigins = new ArrayList<>(List.of("http://localhost:5173", "http://localhost:4173"));
        public List<String> getAllowedOrigins() { return allowedOrigins; }
        public void setAllowedOrigins(List<String> v) { this.allowedOrigins = v; }
    }
}
