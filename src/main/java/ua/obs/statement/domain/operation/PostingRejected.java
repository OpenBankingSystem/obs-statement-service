package ua.obs.statement.domain.operation;

/** An incoming bank fact violates the statement contract. The code is safe to expose to operators. */
public final class PostingRejected extends RuntimeException {
    private final String code;

    public PostingRejected(String code) {
        super(code, null, false, false);
        this.code = code;
    }

    public String code() { return code; }
}
