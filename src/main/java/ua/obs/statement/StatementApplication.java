package ua.obs.statement;

import java.time.Clock;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Bean;
import ua.obs.tls.HybridTls;

@SpringBootApplication
@ConfigurationPropertiesScan
public class StatementApplication {
    @Bean
    Clock statementClock() { return Clock.systemUTC(); }

    public static void main(String[] args) {
        HybridTls.require();
        SpringApplication.run(StatementApplication.class, args);
    }
}
