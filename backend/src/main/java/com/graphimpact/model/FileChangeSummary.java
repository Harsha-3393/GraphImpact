package com.graphimpact.model;

import java.util.List;

public record FileChangeSummary(String changeType, String oldPath, String newPath, boolean testFile,
                                int methodsAdded, int methodsModified, int methodsDeleted,
                                List<String> changedMembers, List<String> parseProblems) {
}
