package com.ecom.logging;

import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Settings of {@link LoggingAspect}, under {@code ecom.logging.aspect}. The shared defaults are in
 * {@code ecom-logging-defaults.yml}; a service can override them in its own {@code application.yml}.
 *
 * @param enabled            false switches the aspect off
 * @param slowCallThreshold  a call that takes longer is logged as a WARN
 * @param expectedExceptions fully qualified class names of exceptions that are a normal answer (not found,
 *                           conflict, invalid input ...): logged at INFO without a stack trace. Subclasses count
 *                           too; names of classes the service does not have are skipped.
 */
@ConfigurationProperties("ecom.logging.aspect")
public record LoggingAspectProperties(
        @DefaultValue("true") boolean enabled,
        @DefaultValue("2s") Duration slowCallThreshold,
        @DefaultValue List<String> expectedExceptions) {
}
