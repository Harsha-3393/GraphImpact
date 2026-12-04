package com.graphimpact.resolve;

/**
 * An invocation the symbol solver could not resolve. GraphImpact never invents an edge for it; instead it is
 * stored on the calling method. {@code projectCandidate} is true when a project method with the same name exists,
 * i.e. the unresolved call might target project code (these matter for impact analysis and are reported).
 */
public record UnresolvedCall(String fromId, String calleeName, int line, String reason, boolean projectCandidate) {
    public String encode() {
        return calleeName + "@" + line + (projectCandidate ? " [project-candidate]" : "") + ": " + reason;
    }
}
