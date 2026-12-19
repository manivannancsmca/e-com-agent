package com.ecom.agent;

import java.util.TimeZone;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * Agent Orchestrator: a customer chats in natural language; a local LLM (Ollama) chooses tools; the tools call the
 * Order, Inventory and Policy services with the customer's own token. Business decisions (ownership, refund
 * eligibility, approval, replacement checks) are made by those services, never by the model.
 *
 * <p>Since Milestone 4 it also runs the out-of-stock replacement workflow: it consumes {@code inventory.item.delayed},
 * proposes in-stock alternatives to the customer, and keeps the workflow state in MySQL ({@code agent_db}).
 */
@SpringBootApplication(scanBasePackages = {"com.ecom.agent", "com.ecom.common.web"})
@ConfigurationPropertiesScan
public class AgentServiceApplication {

    public static void main(String[] args) {
        // MySQL runs in UTC. The MySQL driver converts timestamps using the JVM's time zone, so on a machine set to
        // another zone, expiry times written by Java and compared by SQL would be hours apart.
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        SpringApplication.run(AgentServiceApplication.class, args);
    }
}
