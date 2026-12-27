package ua.obs.statement.domain.statement;

import java.math.BigInteger;
import java.util.Collection;
import java.util.List;
import java.util.TreeMap;
import ua.obs.statement.domain.account.ClientId;
import ua.obs.statement.domain.operation.Direction;

/**
 * Money flow of several companies as if they were one: transfers between the shown accounts are neither income nor
 * expense and are reported separately. Currencies are never added together.
 */
public record CompaniesStatement(StatementPeriod period, List<Company> companies, List<Flow> totals) {
    public record Company(ClientId client, String name, int accounts, List<Flow> flows) {
    }
    /** The two internal sums can differ while the bank has posted only one side, or when a side fell into another period. */
    public record Flow(String currency, Turnover incoming, Turnover outgoing, Turnover internalIncoming, Turnover internalOutgoing) {
        private Flow plus(boolean internal, Direction direction, Turnover value) {
            boolean in = direction == Direction.INCOMING;
            return new Flow(currency, !internal && in ? sum(incoming, value) : incoming, !internal && !in ? sum(outgoing, value) : outgoing,
                    internal && in ? sum(internalIncoming, value) : internalIncoming, internal && !in ? sum(internalOutgoing, value) : internalOutgoing);
        }
    }

    public static List<Flow> flows(Collection<CompaniesTurnover> rows) {
        var result = new TreeMap<String, Flow>();
        for (var row : rows) {
            var currency = row.currency().value();
            result.put(currency, result.getOrDefault(currency, new Flow(currency, Turnover.NONE, Turnover.NONE, Turnover.NONE, Turnover.NONE))
                    .plus(row.internal(), row.direction(), row.turnover()));
        }
        return List.copyOf(result.values());
    }
    private static Turnover sum(Turnover left, Turnover right) {
        BigInteger amount = left.amountMinor().add(right.amountMinor());
        return new Turnover(left.count() + right.count(), amount);
    }
}
