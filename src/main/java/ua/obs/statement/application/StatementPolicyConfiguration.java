package ua.obs.statement.application;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import ua.obs.statement.domain.storage.RetentionPolicy;

@Configuration(proxyBeanMethods = false)
class StatementPolicyConfiguration {
    @Bean
    RetentionPolicy retentionPolicy(StatementPolicyProperties properties) {
        return new RetentionPolicy(properties.hotRetention());
    }
}
