package com.ecom.agent.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;

@Configuration
public class OpenApiConfig {

    @Bean
    OpenAPI openApi() {
        return new OpenAPI()
                .info(new Info().title("Agent Orchestrator API").version("v1")
                        .description("Customer chat with the AI assistant, conversation history, and confirmation "
                                + "of refund requests the assistant prepared."))
                .components(new Components().addSecuritySchemes("bearer",
                        new SecurityScheme().type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT")))
                .addSecurityItem(new SecurityRequirement().addList("bearer"))
                // "/" = the address this document was loaded from: this service for its own Swagger UI, the
                // gateway for the central one (http://localhost:8080/swagger-ui.html), so "Try it out" calls
                // go through the gateway there.
                .addServersItem(new Server().url("/"));
    }
}
