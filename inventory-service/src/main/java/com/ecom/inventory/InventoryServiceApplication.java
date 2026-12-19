package com.ecom.inventory;

import java.util.TimeZone;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication(scanBasePackages = {"com.ecom.inventory", "com.ecom.common.web"})
@ConfigurationPropertiesScan
@EnableScheduling
public class InventoryServiceApplication {

    public static void main(String[] args) {
        // MySQL runs in UTC. The MySQL driver converts timestamps using the JVM's time zone, so on a machine set to
        // another zone, dates written by SQL (NOW(), CURDATE() in the seed data) and dates written by Java would be
        // read back hours apart. Delay days are counted in calendar days, so every date must mean the same instant.
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        SpringApplication.run(InventoryServiceApplication.class, args);
    }
}
