package com.graphimpact.source;

import java.util.List;
import java.util.Set;

/**
 * A method or constructor declared in a named (non-anonymous, non-local) type.
 *
 * @param id             GraphImpact method identity (see {@link com.graphimpact.common.MethodIds})
 * @param bodyHash       hash of the declaration with comments removed and canonical formatting, used to detect
 *                       semantic-text changes while ignoring pure formatting/comment edits
 * @param complexity     McCabe cyclomatic complexity (1 + decision points)
 * @param referencedNames simple names used as variables/fields inside the body (for field-change propagation)
 */
public record ParsedMethod(String id, String classFqn, String name, List<String> paramTypes, String displaySignature,
                           int startLine, int endLine, String bodyHash, int complexity, boolean constructor,
                           boolean isAbstract, boolean isStatic, String visibility, boolean testMethod,
                           boolean entryPoint, Set<String> referencedNames) {
    public int loc() {
        return Math.max(0, endLine - startLine + 1);
    }
}
