package ua.obs.statement.domain.account;

import java.util.List;

/** Accounts of one company that the caller may read now. */
public record CompanyAccounts(ClientId client, String name, List<StatementAccount> accounts) {
    public CompanyAccounts { accounts = List.copyOf(accounts); }
}
