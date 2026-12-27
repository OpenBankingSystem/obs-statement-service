package ua.obs.statement.infrastructure.access;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import ua.obs.statement.domain.account.CompanyAccounts;
import ua.obs.statement.integration.accountwire.CompaniesAccounts;
import ua.obs.statement.integration.accountwire.ListAccountsAcrossCompaniesRequest;
import io.grpc.ManagedChannel;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.netty.GrpcSslContexts;
import io.grpc.netty.NettyChannelBuilder;
import io.netty.handler.ssl.SslContext;
import java.io.File;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;
import ua.obs.statement.domain.StatementProblem;
import ua.obs.statement.domain.account.AccountAccess;
import ua.obs.statement.domain.account.AccountId;
import ua.obs.statement.domain.account.ClientId;
import ua.obs.statement.domain.account.CurrencyCode;
import ua.obs.statement.domain.account.CustomerActor;
import ua.obs.statement.domain.account.StatementAccount;
import ua.obs.statement.domain.operation.PostingRejected;
import ua.obs.statement.domain.operation.Rules;
import ua.obs.statement.integration.accountwire.AccessDecision;
import ua.obs.statement.integration.accountwire.Account;
import ua.obs.statement.integration.accountwire.AccountServiceGrpc;
import ua.obs.statement.integration.accountwire.CheckAccessForUserRequest;
import ua.obs.statement.integration.accountwire.ReadAccountForUserRequest;
import ua.obs.statement.integration.authwire.AccessContextServiceGrpc;
import ua.obs.statement.integration.authwire.ResolveAccessContextRequest;
import ua.obs.statement.integration.authwire.ResolveAccessContextResponse;

/** Consumer contracts only: no access to Auth or Account databases. Nothing is cached. */
@Component
public final class GrpcAccountAccess implements AccountAccess, DisposableBean {
    static final String AUDIENCE = "obs-corporate-api";
    static final String FEATURE = "ACCOUNTS_READ";
    static final String ACTION = "READ";
    private final ExternalCalls calls;
    private ManagedChannel auth;
    private ManagedChannel account;

    public GrpcAccountAccess(DependencyProperties config, ExternalCalls calls) {
        this.calls = calls;
        boolean configured = present(config.auth()) || present(config.account()) || present(config.certificate())
                || present(config.privateKey()) || present(config.ca());
        if (!configured) return;
        if (!present(config.auth()) || !present(config.account()) || !present(config.certificate())
                || !present(config.privateKey()) || !present(config.ca()))
            throw new IllegalArgumentException("Configure Auth, Account and all dependency TLS material together");
        try {
            SslContext tls = GrpcSslContexts.forClient().trustManager(new File(config.ca()))
                    .keyManager(new File(config.certificate()), new File(config.privateKey())).build();
            auth = NettyChannelBuilder.forTarget(config.auth()).sslContext(tls).maxInboundMessageSize(16384).build();
            account = NettyChannelBuilder.forTarget(config.account()).sslContext(tls).maxInboundMessageSize(4 * 1024 * 1024).build();
        } catch (Exception exception) {
            destroy();
            throw new IllegalStateException("Invalid dependency TLS configuration", exception);
        }
    }

    @Override
    public CustomerActor authenticate(String token) {
        if (token == null || token.isBlank() || token.length() > 8192 || token.chars().anyMatch(Character::isWhitespace))
            throw new StatementProblem(StatementProblem.Kind.UNAUTHENTICATED, "INVALID_ACCESS_TOKEN");
        if (auth == null) throw unavailable("AUTHENTICATION_UNAVAILABLE");
        try {
            ResolveAccessContextResponse response = calls.call(() -> AccessContextServiceGrpc.newBlockingStub(auth)
                    .withDeadlineAfter(1500, TimeUnit.MILLISECONDS).resolveAccessContext(ResolveAccessContextRequest.newBuilder()
                            .setAccessToken(token).setExpectedAudience(AUDIENCE).build()));
            UUID user = Rules.canonicalUuid(response.getUserId());
            UUID profile = Rules.canonicalUuid(response.getProfileId());
            if (user == null || profile == null || Rules.canonicalUuid(response.getSessionId()) == null)
                throw unavailable("INVALID_ACCESS_CONTEXT");
            return new CustomerActor(user, profile, ClientId.parse(response.getLegalEntityId()), token);
        } catch (StatusRuntimeException exception) {
            if (exception.getStatus().getCode() == Status.Code.UNAUTHENTICATED)
                throw new StatementProblem(StatementProblem.Kind.UNAUTHENTICATED, "INVALID_ACCESS_TOKEN");
            throw unavailable("AUTHENTICATION_UNAVAILABLE");
        } catch (PostingRejected exception) {
            throw unavailable("INVALID_ACCESS_CONTEXT");
        }
    }

    @Override
    public List<CompanyAccounts> companies(CustomerActor actor, Set<ClientId> requested) {
        if (actor == null) throw new StatementProblem(StatementProblem.Kind.UNAUTHENTICATED, "AUTHENTICATION_REQUIRED");
        if (account == null) throw unavailable("ACCOUNT_SERVICE_UNAVAILABLE");
        try {
            // Account checks every account of every company, so it needs longer than a single read.
            CompaniesAccounts response = calls.call(() -> AccountServiceGrpc.newBlockingStub(account).withDeadlineAfter(8, TimeUnit.SECONDS)
                    .listAccountsAcrossCompanies(ListAccountsAcrossCompaniesRequest.newBuilder().setCorporateContextToken(actor.token())
                            .addAllClientIds(requested.stream().map(ClientId::toString).toList()).build()));
            List<CompanyAccounts> result = new ArrayList<>();
            for (var company : response.getCompaniesList()) {
                ClientId client = ClientId.parse(company.getClientId());
                List<StatementAccount> accounts = new ArrayList<>();
                for (Account item : company.getAccountsList()) {
                    if (!item.hasData() || !company.getClientId().equals(item.getData().getClientId())) throw unavailable("INVALID_ACCOUNT_RESPONSE");
                    accounts.add(new StatementAccount(AccountId.parse(item.getId()), client, new CurrencyCode(item.getData().getCurrencyCode()),
                            item.getData().getAccountNumber(), item.getData().getAccountName(), company.getName()));
                }
                result.add(new CompanyAccounts(client, company.getName(), accounts));
            }
            return result;
        } catch (StatusRuntimeException exception) {
            throw switch (exception.getStatus().getCode()) {
                case UNAUTHENTICATED -> new StatementProblem(StatementProblem.Kind.UNAUTHENTICATED, "INVALID_ACCESS_TOKEN");
                case PERMISSION_DENIED -> new StatementProblem(StatementProblem.Kind.FORBIDDEN, "ACCESS_DENIED");
                case INVALID_ARGUMENT -> StatementProblem.invalid("TOO_MANY_ACCOUNTS");
                default -> unavailable("ACCOUNT_SERVICE_UNAVAILABLE");
            };
        } catch (PostingRejected exception) {
            throw unavailable("INVALID_ACCOUNT_RESPONSE");
        }
    }

    @Override
    public StatementAccount requireStatementAccess(CustomerActor actor, AccountId accountId) {
        if (actor == null) throw new StatementProblem(StatementProblem.Kind.UNAUTHENTICATED, "AUTHENTICATION_REQUIRED");
        if (account == null) throw unavailable("ACCOUNT_SERVICE_UNAVAILABLE");
        try {
            AccessDecision decision = calls.call(() -> AccountServiceGrpc.newBlockingStub(account)
                    .withDeadlineAfter(1500, TimeUnit.MILLISECONDS).checkAccessForUser(CheckAccessForUserRequest.newBuilder()
                            .setCorporateContextToken(actor.token()).setAccountId(accountId.toString())
                            .setFeatureCode(FEATURE).setAction(ACTION).build()));
            if (!decision.getAllowed()) throw new StatementProblem(StatementProblem.Kind.FORBIDDEN, "ACCOUNT_DENIED");
            Account response = calls.call(() -> AccountServiceGrpc.newBlockingStub(account)
                    .withDeadlineAfter(1500, TimeUnit.MILLISECONDS).readAccountForUser(ReadAccountForUserRequest.newBuilder()
                            .setCorporateContextToken(actor.token()).setAccountId(accountId.toString()).build()));
            if (!response.hasData() || !accountId.toString().equals(response.getId()) || response.getRevision() < 1)
                throw unavailable("INVALID_ACCOUNT_RESPONSE");
            if (!actor.client().toString().equals(response.getData().getClientId()))
                throw new StatementProblem(StatementProblem.Kind.FORBIDDEN, "ACCOUNT_DENIED");
            return new StatementAccount(accountId, actor.client(), new CurrencyCode(response.getData().getCurrencyCode()),
                    response.getData().getAccountNumber(), response.getData().getAccountName(), response.getData().getCompanyName());
        } catch (StatusRuntimeException exception) {
            throw switch (exception.getStatus().getCode()) {
                case UNAUTHENTICATED -> new StatementProblem(StatementProblem.Kind.UNAUTHENTICATED, "INVALID_ACCESS_TOKEN");
                case PERMISSION_DENIED, NOT_FOUND -> new StatementProblem(StatementProblem.Kind.FORBIDDEN, "ACCOUNT_DENIED");
                default -> unavailable("ACCOUNT_SERVICE_UNAVAILABLE");
            };
        } catch (PostingRejected exception) {
            throw unavailable("INVALID_ACCOUNT_RESPONSE");
        }
    }

    @Override
    public void destroy() {
        if (auth != null) auth.shutdownNow();
        if (account != null) account.shutdownNow();
    }

    private static StatementProblem unavailable(String code) { return new StatementProblem(StatementProblem.Kind.UNAVAILABLE, code); }

    private static boolean present(String value) { return value != null && !value.isBlank(); }
}
