package ua.obs.statement.domain.storage;

/** Storage could not complete an operation; the caller may retry. Details are never exposed. */
public final class StatementStorageUnavailable extends RuntimeException {
    public StatementStorageUnavailable(String message, Throwable cause) {
        super(message, cause);
    }
}
