package com.graphimpact.resolve;

import com.graphimpact.source.ParsedFile;

import java.util.List;

/** Structural facts plus resolved dependencies of one file. */
public record ResolvedFile(ParsedFile parsed, List<CallEdge> calls, List<OverrideEdge> overrides,
                           List<TypeRelation> typeRelations, List<UnresolvedCall> unresolved,
                           int externalCalls, List<String> unresolvedSupertypes) {
}
