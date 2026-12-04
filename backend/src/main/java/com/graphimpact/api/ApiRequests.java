package com.graphimpact.api;

import com.graphimpact.graph.UpdateMode;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;

/** Request bodies of the REST API. */
public final class ApiRequests {
    private ApiRequests() {
    }

    public record RegisterRepository(@NotBlank(message = "path is required") String path, String name) {
    }

    public record IndexRequest(String commit, UpdateMode mode) {
    }

    public record ImpactRequest(@NotBlank(message = "baseCommit is required") String baseCommit,
                                @NotBlank(message = "targetCommit is required") String targetCommit,
                                @Min(1) @Max(20) Integer maxDepth) {
    }

    public record MineHistoryRequest(String revision, @Min(1) @Max(100000) Integer maxCommits) {
    }

    public record CoverageRequest(@NotBlank(message = "path is required") String path, boolean aggregate, Boolean replace) {
    }

    public record IncrementalEvalRequest(@NotBlank String fromCommit, String toCommit, @Min(1) @Max(1000) Integer maxSteps,
                                         Boolean checkConsistency) {
    }

    public record ImpactEvalRequest(String toCommit, @Min(1) @Max(5000) Integer maxCommits, @Min(1) @Max(20) Integer maxDepth) {
    }

    public record TestEvalRequest(@Min(1) @Max(100000) Integer maxMethods, @Min(1) @Max(20) Integer maxDepth) {
    }
}
