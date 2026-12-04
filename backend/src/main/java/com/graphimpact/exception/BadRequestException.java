package com.graphimpact.exception;

/** Thrown for semantically invalid requests. */
public class BadRequestException extends GraphImpactException {
    public BadRequestException(String message) {
        super(400, message);
    }

    public BadRequestException(String message, Throwable cause) {
        super(400, message, cause);
    }
}
