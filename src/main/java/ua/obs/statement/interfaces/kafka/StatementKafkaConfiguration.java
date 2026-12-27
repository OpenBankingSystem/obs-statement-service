package ua.obs.statement.interfaces.kafka;

import org.springframework.boot.kafka.autoconfigure.ConcurrentKafkaListenerContainerFactoryConfigurer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.ExponentialBackOff;

@Configuration(proxyBeanMethods = false)
class StatementKafkaConfiguration {
    /** Batch listeners on virtual threads; a failed batch is retried forever with bounded backoff. */
    @Bean
    ConcurrentKafkaListenerContainerFactory<Object, Object> kafkaListenerContainerFactory(
            ConcurrentKafkaListenerContainerFactoryConfigurer configurer, ConsumerFactory<Object, Object> consumers) {
        ConcurrentKafkaListenerContainerFactory<Object, Object> factory = new ConcurrentKafkaListenerContainerFactory<>();
        configurer.configure(factory, consumers);
        factory.setBatchListener(true);
        ContainerProperties container = factory.getContainerProperties();
        container.setAckMode(ContainerProperties.AckMode.BATCH);
        container.setSyncCommits(true);
        container.setLogContainerConfig(false);
        SimpleAsyncTaskExecutor executor = new SimpleAsyncTaskExecutor("statement-ingest-");
        executor.setVirtualThreads(true);
        container.setListenerTaskExecutor(executor);
        ExponentialBackOff backOff = new ExponentialBackOff(1000L, 2.0);
        backOff.setMaxInterval(60_000L);
        DefaultErrorHandler errors = new DefaultErrorHandler((record, exception) -> {
            throw new IllegalStateException("STATEMENT_BATCH_NOT_STORED");
        }, backOff);
        errors.setAckAfterHandle(false);
        errors.setCommitRecovered(false);
        factory.setCommonErrorHandler(errors);
        return factory;
    }
}
