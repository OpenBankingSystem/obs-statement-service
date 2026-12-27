package ua.obs.statement.application;

import java.util.function.Consumer;
import ua.obs.statement.domain.operation.AccountOperation;
import ua.obs.statement.domain.statement.AccountStatement;

/** Statement header plus a one-shot stream of its movements in statement order. */
public record StatementExport(AccountStatement statement, Operations operations) {
    @FunctionalInterface
    public interface Operations {
        void forEach(Consumer<AccountOperation> sink);
    }
}
