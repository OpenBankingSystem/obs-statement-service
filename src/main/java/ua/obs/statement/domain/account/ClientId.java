package ua.obs.statement.domain.account;

import java.util.UUID;
import ua.obs.statement.domain.operation.PostingRejected;
import ua.obs.statement.domain.operation.Rules;

public record ClientId(UUID value) {
    public ClientId {
        if (value == null || value.variant() != 2) throw new PostingRejected("INVALID_CLIENT_ID");
    }

    public static ClientId parse(String text) {
        UUID value = Rules.canonicalUuid(text);
        if (value == null) throw new PostingRejected("INVALID_CLIENT_ID");
        return new ClientId(value);
    }

    @Override public String toString() { return value.toString(); }
}
