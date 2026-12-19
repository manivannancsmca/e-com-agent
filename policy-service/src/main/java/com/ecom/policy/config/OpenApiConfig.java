package com.ecom.policy.config;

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
                .info(new Info().title("Policy & Knowledge API").version("v1")
                        .description("Versioned company policies: PDF/Markdown ingestion and policy search "
                                + "with source references."))
                .components(new Components().addSecuritySchemes("bearer",
                        new SecurityScheme().type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT")))
                .addSecurityItem(new SecurityRequirement().addList("bearer"))
                // "/" = the address this document was loaded from: this service for its own Swagger UI, the
                // gateway for the central one (http://localhost:8080/swagger-ui.html), so "Try it out" calls
                // go through the gateway there.
                .addServersItem(new Server().url("/"));
    }
}
