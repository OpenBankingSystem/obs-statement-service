package ua.obs.statement.domain.statement;

import ua.obs.statement.domain.account.AccountId;
import ua.obs.statement.domain.account.CurrencyCode;
import ua.obs.statement.domain.operation.Direction;

/** One account's movements in one direction. Internal ones have another shown account as the counterparty. */
public record CompaniesTurnover(AccountId account, CurrencyCode currency, Direction direction, boolean internal, Turnover turnover) {
}
