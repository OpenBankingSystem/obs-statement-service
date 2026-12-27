package ua.obs.statement.domain.account;

import java.util.UUID;

/** Authenticated corporate user. The token is transient and must never be stored or logged. */
public record CustomerActor(UUID userId, UUID profileId, ClientId client, String token) {
    public CustomerActor {
        if (userId == null || profileId == null || client == null || token == null)
            throw new IllegalArgumentException("Incomplete customer context");
    }

    @Override public String toString() { return "CustomerActor[user=" + userId + ", client=" + client + "]"; }
}
