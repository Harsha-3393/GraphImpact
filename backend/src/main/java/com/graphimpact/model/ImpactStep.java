package com.graphimpact.model;

import java.util.List;

/**
 * One node of an impact path, ordered from the changed method to the impacted method.
 *
 * @param relationToPrevious how this method depends on the previous step: CALLS (it invokes the previous method)
 *                           or DYNAMIC_DISPATCH (it is the supertype declaration the previous method overrides, so calls
 *                           to it may execute the previous method). Null for the first (changed) step.
 * @param callKinds          resolved call kinds (METHOD_CALL, STATIC_CALL, CONSTRUCTOR_CALL, ...)
 * @param lines              source lines of the call sites in this method
 */
public record ImpactStep(String methodId, String label, String relationToPrevious, List<String> callKinds, List<Long> lines) {
}
