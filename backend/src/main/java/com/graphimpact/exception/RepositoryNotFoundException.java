package com.graphimpact.exception;

/** Thrown when a registered repository id does not exist. */
public class RepositoryNotFoundException extends GraphImpactException {
    public RepositoryNotFoundException(String message) {
        super(404, message);
    }

    public RepositoryNotFoundException(String message, Throwable cause) {
        super(404, message, cause);
    }
}
