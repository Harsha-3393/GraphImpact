package com.graphimpact.git;

/**
 * A Java file change between two commits. For ADDED, oldPath is null; for DELETED, newPath is null.
 * For RENAMED, both are set (rename detection is performed by JGit's similarity-based RenameDetector).
 */
public record FileChange(FileChangeType type, String oldPath, String newPath) {
    public String path() {
        return newPath != null ? newPath : oldPath;
    }
}
