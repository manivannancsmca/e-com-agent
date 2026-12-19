package com.ecom.events.consumer;

import java.time.Clock;

import org.apache.kafka.common.TopicPartition;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

import com.ecom.events.EventReader;
import com.ecom.events.EventsProperties;
import com.ecom.events.Topics;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * For a service that consumes events: {@code @Import(ConsumerConfiguration.class)}. The service's own Flyway
 * migration creates the {@code processed_events} table.
 *
 * <p>Error handling for every {@code @KafkaListener} of the service: a message whose handler throws is retried
 * {@code ecom.events.consumer.max-retries} times, then copied to {@code <topic>.DLT} (same partition) and skipped,
 * so one bad message does not stop the others. A message that is not valid JSON goes to the dead-letter topic at
 * once, because retrying cannot fix it. The consuming service declares the dead-letter topics it needs.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(EventsProperties.class)
public class ConsumerConfiguration {

    @Bean
    EventReader eventReader(JsonMapper json) {
        return new EventReader(json);
    }

    @Bean
    ProcessedEvents processedEvents(JdbcTemplate jdbc, ObjectProvider<Clock> clock) {
        return new ProcessedEvents(jdbc, clock.getIfAvailable(Clock::systemUTC));
    }

    /** Spring Boot applies this error handler to the listener containers it creates. */
    @Bean
    DefaultErrorHandler kafkaErrorHandler(KafkaTemplate<String, String> kafka, EventsProperties properties) {
        var deadLetter = new DeadLetterPublishingRecoverer(kafka,
                (record, failure) -> new TopicPartition(Topics.deadLetter(record.topic()), record.partition()));
        var retry = new FixedBackOff(properties.consumer().retryInterval().toMillis(),
                properties.consumer().maxRetries());
        var handler = new DefaultErrorHandler(deadLetter, retry);
        handler.addNotRetryableExceptions(JacksonException.class, IllegalArgumentException.class);
        return handler;
    }
}
