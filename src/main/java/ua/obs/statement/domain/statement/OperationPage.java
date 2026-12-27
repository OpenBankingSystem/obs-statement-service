package ua.obs.statement.domain.statement;

import java.util.List;
import ua.obs.statement.domain.operation.AccountOperation;
import ua.obs.statement.domain.storage.StorageTier;

/** Statement order: booking date, posting time, bank operation id. The next cursor is null on the last page. */
public record OperationPage(List<AccountOperation> operations, OperationCursor next, StorageTier tier) {
    public OperationPage {
        operations = List.copyOf(operations);
    }
}
