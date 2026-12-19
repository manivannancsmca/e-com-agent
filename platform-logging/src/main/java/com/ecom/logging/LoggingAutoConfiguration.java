package com.ecom.logging;

import java.util.List;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.util.ClassUtils;

/**
 * Registers {@link LoggingAspect} in every service that depends on platform-logging. Spring Boot finds this class
 * through {@code META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports}, so the services
 * need no {@code @Import} or extra package to scan.
 */
@AutoConfiguration
@EnableConfigurationProperties(LoggingAspectProperties.class)
public class LoggingAutoConfiguration {

    @Bean
    @ConditionalOnBooleanProperty(name = "ecom.logging.aspect.enabled", matchIfMissing = true)
    LoggingAspect loggingAspect(LoggingAspectProperties properties) {
        return new LoggingAspect(properties.slowCallThreshold(), loadClasses(properties.expectedExceptions()));
    }

    /** Turns class names into classes, skipping the ones this service does not have (another service's classes). */
    static List<Class<?>> loadClasses(List<String> classNames) {
        ClassLoader classLoader = ClassUtils.getDefaultClassLoader();
        return classNames.stream()
                .filter(name -> ClassUtils.isPresent(name, classLoader))
                .<Class<?>>map(name -> ClassUtils.resolveClassName(name, classLoader))
                .toList();
    }
}
