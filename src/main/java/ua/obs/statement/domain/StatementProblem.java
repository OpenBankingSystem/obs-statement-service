package ua.obs.statement.domain;

/** A caller or dependency problem with a stable code that is safe to return. */
public final class StatementProblem extends RuntimeException {
    public enum Kind { INVALID_ARGUMENT, UNAUTHENTICATED, FORBIDDEN, NOT_FOUND, UNAVAILABLE }

    private final Kind kind;
    private final String code;

    public StatementProblem(Kind kind, String code) {
        super(code, null, false, false);
        this.kind = kind;
        this.code = code;
    }

    public static StatementProblem invalid(String code) { return new StatementProblem(Kind.INVALID_ARGUMENT, code); }

    public Kind kind() { return kind; }

    public String code() { return code; }
}
