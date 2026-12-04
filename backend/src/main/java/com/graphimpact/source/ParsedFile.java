package com.graphimpact.source;

import java.util.List;
import java.util.Set;

/**
 * Result of parsing one Java file without symbol resolution.
 *
 * @param referencedTypes simple names of all types mentioned in the file (imports, type usages, static-call scopes).
 *                        Used by the incremental updater to find files whose resolution may depend on a changed type.
 * @param problems        parse problems; if non-empty the file may be only partially analysed
 */
public record ParsedFile(String path, String packageName, boolean testFile, List<ParsedClass> classes,
                         List<ParsedMethod> methods, Set<String> referencedTypes, List<String> problems,
                         String contentHash) {
    public boolean parsedSuccessfully() {
        return problems.isEmpty();
    }
}
