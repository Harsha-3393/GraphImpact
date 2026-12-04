package com.graphimpact.source;

import java.util.List;
import java.util.Map;

/**
 * A named type declaration. {@code memberHashes} maps every non-method member (field variables, enum constants,
 * initializer blocks) to a content hash so that class-level (non-method) changes can be detected and propagated
 * to the methods that use the changed fields.
 */
public record ParsedClass(String fqn, String simpleName, String packageName, String kind, int startLine, int endLine,
                          boolean entryPoint, List<String> annotations, List<String> extendsNames,
                          List<String> implementsNames, Map<String, String> memberHashes) {
}
