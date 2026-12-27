package ua.obs.statement.domain.account;

import java.util.List;
import java.util.Set;

/** Identity and per-account authorization owned by the Auth and Account services. */
public interface AccountAccess {
    CustomerActor authenticate(String accessToken);

    /** Every company of the caller, or only the requested ones; a company of somebody else is denied. */
    List<CompanyAccounts> companies(CustomerActor actor, Set<ClientId> requested);

    /** Requires ACCOUNTS_READ/READ for the account and returns it; denies accounts of other companies. */
    StatementAccount requireStatementAccess(CustomerActor actor, AccountId account);
}
