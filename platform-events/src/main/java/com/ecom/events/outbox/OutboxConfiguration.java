package com.ecom.events.outbox;

import java.time.Clock;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.transaction.PlatformTransactionManager;

import com.ecom.events.EventsProperties;

import tools.jackson.databind.json.JsonMapper;

/**
 * For a service that publishes events: {@code @Import(OutboxConfiguration.class)}. The service's own Flyway
 * migration creates the {@code outbox_events} table (platform-events/README.md has its definition).
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@EnableConfigurationProperties(EventsProperties.class)
public class OutboxConfiguration {

    @Bean
    OutboxWriter outboxWriter(JdbcTemplate jdbc, JsonMapper json, ObjectProvider<Clock> clock) {
        return new OutboxWriter(jdbc, json, clock.getIfAvailable(Clock::systemUTC));
    }

    @Bean
    @ConditionalOnProperty(name = "ecom.events.relay.enabled", havingValue = "true", matchIfMissing = true)
    OutboxRelay outboxRelay(JdbcTemplate jdbc, KafkaTemplate<String, String> kafka,
            PlatformTransactionManager transactionManager, EventsProperties properties, ObjectProvider<Clock> clock) {
        return new OutboxRelay(jdbc, kafka, transactionManager, properties, clock.getIfAvailable(Clock::systemUTC));
    }
}
