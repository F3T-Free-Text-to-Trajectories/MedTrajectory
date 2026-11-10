package uk.ac.kcl.medtraj.api.web;

import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientResponseException;

@Slf4j
@RestControllerAdvice
public class ApiExceptionHandler {

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail badRequest(IllegalArgumentException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
    }

    @ExceptionHandler(ResourceAccessException.class)
    ProblemDetail storeUnavailable(ResourceAccessException e) {
        log.warn("Data store unavailable: {}", e.getMessage());
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE,
                "The search store is not reachable. Please try again shortly.");
    }

    @ExceptionHandler(RestClientResponseException.class)
    ProblemDetail storeError(RestClientResponseException e) {
        log.error("OpenSearch error {}: {}", e.getStatusCode(), e.getResponseBodyAsString());
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_GATEWAY, "The search store rejected the request.");
    }
}
