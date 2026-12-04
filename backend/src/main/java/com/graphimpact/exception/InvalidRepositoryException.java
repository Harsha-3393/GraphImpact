package com.graphimpact.exception;

/** Thrown when a path is not a readable Git repository. */
public class InvalidRepositoryException extends GraphImpactException {
    public InvalidRepositoryException(String message) {
        super(400, message);
    }

    public InvalidRepositoryException(String message, Throwable cause) {
        super(400, message, cause);
    }
}
