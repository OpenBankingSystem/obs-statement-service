package ua.obs.statement.domain.account;

/** Authoritative account snapshot from the Account service, read with the caller's access. */
public record StatementAccount(AccountId id, ClientId client, CurrencyCode currency, String accountNumber,
                               String accountName, String companyName) {
    public StatementAccount {
        if (id == null || client == null || currency == null) throw new IllegalArgumentException("Incomplete account");
    }
}
