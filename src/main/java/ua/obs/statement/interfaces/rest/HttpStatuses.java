package ua.obs.statement.interfaces.rest;

import ua.obs.statement.domain.StatementProblem;

final class HttpStatuses {
    private HttpStatuses() {}

    static int of(StatementProblem problem) {
        return switch (problem.kind()) {
            case INVALID_ARGUMENT -> 400;
            case UNAUTHENTICATED -> 401;
            case FORBIDDEN -> 403;
            case NOT_FOUND -> 404;
            case UNAVAILABLE -> 503;
        };
    }
}
