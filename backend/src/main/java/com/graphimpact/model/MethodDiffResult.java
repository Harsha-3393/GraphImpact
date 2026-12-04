package com.graphimpact.model;

import java.util.List;

public record MethodDiffResult(String baseCommit, String targetCommit, List<FileChangeSummary> files,
                               List<MethodChange> methods) {
    public long count(String type) {
        return methods.stream().filter(m -> m.changeType().equals(type)).count();
    }
}
