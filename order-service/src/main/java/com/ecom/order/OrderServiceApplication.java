package com.ecom.order;

import java.util.TimeZone;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication(scanBasePackages = {"com.ecom.order", "com.ecom.common.web"})
@ConfigurationPropertiesScan
public class OrderServiceApplication {

    public static void main(String[] args) {
        // MySQL runs in UTC. The MySQL driver converts timestamps using the JVM's time zone, so on a machine set
        // to another zone, dates written by SQL (NOW() in the seed data) and dates written by Java would be read
        // back hours apart. Refund windows count calendar days, so every date must mean the same instant.
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        SpringApplication.run(OrderServiceApplication.class, args);
    }
}
