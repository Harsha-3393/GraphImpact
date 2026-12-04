package com.graphimpact.api;

import com.graphimpact.exception.GraphImpactException;
import jakarta.validation.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.List;

/** Maps errors to RFC 7807 problem details with a clear message. */
@RestControllerAdvice
public class ApiExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(GraphImpactException.class)
    public ProblemDetail domain(GraphImpactException e) {
        HttpStatus status = HttpStatus.resolve(e.getStatus());
        if (status == null || status.is5xxServerError()) {
            log.error("Request failed", e);
        } else {
            log.info("Request rejected ({}): {}", e.getStatus(), e.getMessage());
        }
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(status == null ? HttpStatus.INTERNAL_SERVER_ERROR : status, e.getMessage());
        pd.setTitle(e.getClass().getSimpleName().replace("Exception", ""));
        return pd;
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ProblemDetail validation(MethodArgumentNotValidException e) {
        List<String> errors = e.getBindingResult().getFieldErrors().stream()
                .map(f -> f.getField() + ": " + f.getDefaultMessage()).toList();
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, String.join("; ", errors));
        pd.setTitle("ValidationFailed");
        return pd;
    }

    @ExceptionHandler({ConstraintViolationException.class, HttpMessageNotReadableException.class,
            MissingServletRequestParameterException.class, IllegalArgumentException.class})
    public ProblemDetail badRequest(Exception e) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
        pd.setTitle("BadRequest");
        return pd;
    }

    @ExceptionHandler(Exception.class)
    public ProblemDetail unexpected(Exception e) {
        if (e instanceof org.springframework.web.ErrorResponse framework) {
            // Spring MVC exceptions (unknown route, wrong HTTP method, unsupported media type, ...) keep their status
            return framework.getBody();
        }
        log.error("Unexpected error", e);
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR,
                "Unexpected error: " + e.getClass().getSimpleName() + (e.getMessage() == null ? "" : " - " + e.getMessage()));
        pd.setTitle("InternalError");
        return pd;
    }
}
