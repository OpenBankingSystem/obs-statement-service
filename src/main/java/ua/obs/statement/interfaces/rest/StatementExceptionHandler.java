package ua.obs.statement.interfaces.rest;

import org.springframework.http.ResponseEntity;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import ua.obs.statement.domain.StatementProblem;

@RestControllerAdvice
public class StatementExceptionHandler {
    public record ErrorResponse(String code) {}

    @ExceptionHandler(StatementProblem.class)
    ResponseEntity<ErrorResponse> problem(StatementProblem problem) {
        return ResponseEntity.status(HttpStatuses.of(problem)).header("Cache-Control", "no-store").body(new ErrorResponse(problem.code()));
    }

    @ExceptionHandler({MethodArgumentTypeMismatchException.class, MissingServletRequestParameterException.class,
            HandlerMethodValidationException.class})
    ResponseEntity<ErrorResponse> invalid(Exception exception) {
        return ResponseEntity.badRequest().body(new ErrorResponse("INVALID_REQUEST"));
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    ResponseEntity<ErrorResponse> methodNotAllowed(HttpRequestMethodNotSupportedException exception) {
        return ResponseEntity.status(405).body(new ErrorResponse("METHOD_NOT_ALLOWED"));
    }

    @ExceptionHandler(NoResourceFoundException.class)
    ResponseEntity<ErrorResponse> notFound(NoResourceFoundException exception) {
        return ResponseEntity.status(404).body(new ErrorResponse("RESOURCE_NOT_FOUND"));
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ErrorResponse> unexpected(Exception exception) {
        return ResponseEntity.internalServerError().body(new ErrorResponse("INTERNAL_ERROR"));
    }
}
