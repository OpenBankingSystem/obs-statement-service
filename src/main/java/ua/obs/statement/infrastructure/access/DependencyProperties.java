package ua.obs.statement.infrastructure.access;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("statement.dependencies")
public record DependencyProperties(String auth, String account, String certificate, String privateKey, String ca) {}
