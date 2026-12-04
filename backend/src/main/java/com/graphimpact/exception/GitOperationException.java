package com.graphimpact.exception;

/** Thrown when a Git operation fails (unknown revision, corrupt object, I/O). */
public class GitOperationException extends GraphImpactException {
    public GitOperationException(String message) {
        super(422, message);
    }

    public GitOperationException(String message, Throwable cause) {
        super(422, message, cause);
    }
}
