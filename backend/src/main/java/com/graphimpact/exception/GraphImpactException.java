package com.graphimpact.exception;

/** Base type for all domain errors; carries an HTTP-ish status hint used by the API layer. */
public class GraphImpactException extends RuntimeException {
    private final int status;

    public GraphImpactException(int status, String message) {
        super(message);
        this.status = status;
    }

    public GraphImpactException(int status, String message, Throwable cause) {
        super(message, cause);
        this.status = status;
    }

    public int getStatus() {
        return status;
    }
}
