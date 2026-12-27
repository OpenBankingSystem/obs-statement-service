package ua.obs.statement.interfaces.rest;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ua.obs.statement.application.CompaniesStatementQueries;
import ua.obs.statement.domain.StatementProblem;
import ua.obs.statement.domain.account.AccountId;
import ua.obs.statement.domain.account.ClientId;
import ua.obs.statement.domain.account.CustomerActor;
import ua.obs.statement.domain.account.StatementAccount;
import ua.obs.statement.domain.operation.Direction;
import ua.obs.statement.domain.operation.PostingRejected;
import ua.obs.statement.domain.statement.CompaniesStatement;

/** Not limited to the company selected in the session. */
@RestController
@RequestMapping("/api/v1/statements/companies")
public class CompaniesStatementController {
    record CompanyView(String companyId, String name, int accounts, List<CompaniesStatement.Flow> flows) {}
    record SummaryView(LocalDate from, LocalDate to, List<CompanyView> companies, List<CompaniesStatement.Flow> totals) {}
    record OperationView(String companyId, String companyName, String accountId, String accountNumber, boolean internal, StatementViews.OperationView operation) {}
    record PageView(LocalDate from, LocalDate to, List<OperationView> operations, String nextPageToken) {}
    private final CompaniesStatementQueries queries;

    public CompaniesStatementController(CompaniesStatementQueries queries) { this.queries = queries; }

    @GetMapping("/summary")
    public SummaryView summary(@CurrentCustomer CustomerActor actor, @RequestParam(defaultValue = "") Set<UUID> companyIds,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        CompaniesStatement found = queries.summary(actor, companies(companyIds), from, to);
        return new SummaryView(from, to, found.companies().stream().map(company -> new CompanyView(company.client().toString(), company.name(),
                company.accounts(), company.flows())).toList(), found.totals());
    }

    @GetMapping("/operations")
    public PageView operations(@CurrentCustomer CustomerActor actor, @RequestParam(defaultValue = "") Set<UUID> companyIds,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) Direction direction, @RequestParam(required = false) Boolean internal,
            @RequestParam(required = false) String pageToken, @RequestParam(defaultValue = "50") int size) {
        var page = queries.operations(actor, companies(companyIds), from, to, direction, internal, pageToken, size);
        Map<AccountId, StatementAccount> accounts = new HashMap<>();
        page.companies().forEach(company -> company.accounts().forEach(account -> accounts.put(account.id(), account)));
        return new PageView(from, to, page.operations().operations().stream().map(operation -> {
            StatementAccount account = accounts.get(operation.account());
            return new OperationView(account.client().toString(), account.companyName(), account.id().toString(), account.accountNumber(),
                    operation.counterparty().iban() != null && page.ownIbans().contains(operation.counterparty().iban()), StatementViews.operation(operation));
        }).toList(), page.operations().next() == null ? null : page.operations().next().encode());
    }

    private static Set<ClientId> companies(Set<UUID> values) {
        try {
            return values.stream().map(ClientId::new).collect(Collectors.toSet());
        } catch (PostingRejected rejection) {
            throw StatementProblem.invalid("INVALID_COMPANY_ID");
        }
    }
}
