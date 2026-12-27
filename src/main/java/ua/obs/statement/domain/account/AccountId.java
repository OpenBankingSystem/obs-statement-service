package ua.obs.statement.domain.account;

import java.util.UUID;
import ua.obs.statement.domain.operation.PostingRejected;
import ua.obs.statement.domain.operation.Rules;

public record AccountId(UUID value) {
    public AccountId {
        if (value == null || value.variant() != 2) throw new PostingRejected("INVALID_ACCOUNT_ID");
    }

    public static AccountId parse(String text) {
        UUID value = Rules.canonicalUuid(text);
        if (value == null) throw new PostingRejected("INVALID_ACCOUNT_ID");
        return new AccountId(value);
    }

    @Override public String toString() { return value.toString(); }
}
