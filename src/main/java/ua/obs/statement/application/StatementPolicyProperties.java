package ua.obs.statement.application;

import java.time.Duration;
import java.time.Period;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("statement.policy")
public record StatementPolicyProperties(Period hotRetention, Duration maxClockSkew, int maxStatementDays) {
    public StatementPolicyProperties {
        if (maxClockSkew == null || maxClockSkew.isNegative() || maxClockSkew.compareTo(Duration.ofHours(1)) > 0)
            throw new IllegalArgumentException("Clock skew tolerance must be between zero and one hour");
        if (maxStatementDays < 1 || maxStatementDays > 3660) throw new IllegalArgumentException("Statement period limit must be 1..3660 days");
    }
}
