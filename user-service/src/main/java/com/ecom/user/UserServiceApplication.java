package com.ecom.user;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * User Management service. Also scans {@code com.ecom.common.web} for the shared error handler and
 * correlation-id filter.
 */
@SpringBootApplication(scanBasePackages = {"com.ecom.user", "com.ecom.common.web"})
@ConfigurationPropertiesScan
public class UserServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(UserServiceApplication.class, args);
    }
}
