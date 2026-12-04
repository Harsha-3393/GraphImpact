package com.graphimpact.exception;

/** Thrown when source analysis or graph maintenance fails. */
public class AnalysisException extends GraphImpactException {
    public AnalysisException(String message) {
        super(500, message);
    }

    public AnalysisException(String message, Throwable cause) {
        super(500, message, cause);
    }
}
