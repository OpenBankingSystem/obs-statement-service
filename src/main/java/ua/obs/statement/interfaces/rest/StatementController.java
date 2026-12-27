package ua.obs.statement.interfaces.rest;

import java.time.LocalDate;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
import ua.obs.statement.application.StatementExport;
import ua.obs.statement.application.StatementQueries;
import ua.obs.statement.domain.StatementProblem;
import ua.obs.statement.domain.account.AccountId;
import ua.obs.statement.domain.account.CustomerActor;
import ua.obs.statement.domain.operation.Direction;
import ua.obs.statement.domain.operation.PostingRejected;
import ua.obs.statement.domain.statement.OperationPage;
import ua.obs.statement.domain.statement.StatementPeriod;

@RestController
@RequestMapping("/api/v1/statements/accounts/{accountId}")
public class StatementController {
    private final StatementQueries queries;

    public StatementController(StatementQueries queries) { this.queries = queries; }

    @GetMapping("/statement")
    public StatementViews.StatementView statement(@CurrentCustomer CustomerActor actor, @PathVariable UUID accountId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return StatementViews.statement(queries.statement(actor, account(accountId), from, to));
    }

    @GetMapping("/statement/operations")
    public StatementViews.OperationPageView operations(@CurrentCustomer CustomerActor actor, @PathVariable UUID accountId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "ALL") String direction, @RequestParam(required = false) String pageToken,
            @RequestParam(defaultValue = "50") int size) {
        OperationPage page = queries.operations(actor, account(accountId), from, to, direction(direction), pageToken, size);
        return StatementViews.page(accountId.toString(), new StatementPeriod(from, to), page);
    }

    @GetMapping("/statement.csv")
    public ResponseEntity<StreamingResponseBody> csv(@CurrentCustomer CustomerActor actor, @PathVariable UUID accountId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        StatementExport export = queries.export(actor, account(accountId), from, to);
        String filename = "statement-" + accountId + "-" + from + "-" + to + ".csv";
        StreamingResponseBody body = output -> StatementCsv.write(export, output);
        return ResponseEntity.ok().contentType(new MediaType("text", "csv", java.nio.charset.StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(filename).build().toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store").body(body);
    }

    private static AccountId account(UUID value) {
        try {
            return new AccountId(value);
        } catch (PostingRejected rejection) {
            throw StatementProblem.invalid("INVALID_ACCOUNT_ID");
        }
    }

    private static Direction direction(String value) {
        return switch (value) {
            case "ALL" -> null;
            case "INCOMING" -> Direction.INCOMING;
            case "OUTGOING" -> Direction.OUTGOING;
            default -> throw StatementProblem.invalid("INVALID_DIRECTION");
        };
    }
}
