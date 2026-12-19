package com.ecom.policy;

import java.util.TimeZone;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * Policy &amp; Knowledge service: stores versioned company policies (PDF / Markdown), splits them into
 * chunks, embeds the chunks with a local model and answers policy searches with source references.
 */
@SpringBootApplication(scanBasePackages = {"com.ecom.policy", "com.ecom.common.web"})
@ConfigurationPropertiesScan
public class PolicyServiceApplication {

    public static void main(String[] args) {
        // The PostgreSQL driver sends the JVM's time zone name when it connects, and PostgreSQL 17 rejects
        // old aliases such as "Asia/Calcutta" (a common Windows default). All dates here are UTC anyway.
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        SpringApplication.run(PolicyServiceApplication.class, args);
    }
}
