package com.ecom.logging;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

/**
 * Adds the shared logging settings from {@code ecom-logging-defaults.yml} to every service that depends on
 * platform-logging, so the settings are written once instead of in every {@code application.yml}.
 *
 * <p>They are added with the lowest priority: a service's {@code application.yml}, the {@code .env} file,
 * environment variables and command-line arguments all win over them.
 *
 * <p>Spring Boot runs this class (registered in {@code META-INF/spring.factories}) after it has read the
 * service's own configuration and before it sets up logging, so the logging system sees these values.
 */
public class LoggingDefaultsEnvironmentPostProcessor implements EnvironmentPostProcessor {

    static final String DEFAULTS_FILE = "ecom-logging-defaults.yml";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        try {
            List<PropertySource<?>> defaults = new YamlPropertySourceLoader()
                    .load("ecom-logging-defaults", new ClassPathResource(DEFAULTS_FILE));
            // addLast = lowest priority. Calling it twice (tests, restarts) replaces the source, it does not add a second.
            defaults.forEach(environment.getPropertySources()::addLast);
        } catch (IOException ex) {
            throw new UncheckedIOException("Cannot read " + DEFAULTS_FILE + " from platform-logging", ex);
        }
    }
}
