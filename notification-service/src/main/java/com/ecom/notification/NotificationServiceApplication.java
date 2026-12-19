package com.ecom.notification;

import java.util.TimeZone;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * Notification service (Milestone 4): turns Kafka events into notifications for customers and for the supervisors'
 * inbox, and serves them over REST.
 */
@SpringBootApplication(scanBasePackages = {"com.ecom.notification", "com.ecom.common.web"})
@ConfigurationPropertiesScan
public class NotificationServiceApplication {

    public static void main(String[] args) {
        // MySQL runs in UTC and the MySQL driver converts timestamps using the JVM's time zone. Running the JVM in
        // UTC too keeps every stored time the same instant, whatever the machine's own zone is.
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        SpringApplication.run(NotificationServiceApplication.class, args);
    }
}
