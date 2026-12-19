package com.ecom.policy.qdrant;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.util.StringUtils;

import io.qdrant.client.QdrantClient;
import io.qdrant.client.QdrantGrpcClient;

/**
 * Step 1, connect: one {@link QdrantClient} for the whole service. Spring closes it on shutdown.
 * {@code @EnableAsync} and {@code @EnableScheduling} switch on the background work of {@link QdrantAutoSync}.
 */
@Configuration
@EnableAsync
@EnableScheduling
public class QdrantConfig {

    /**
     * Creating the client does not connect yet: the first call does. So the service also starts while Qdrant is
     * down. For the same reason the client's own version check is off: it would call the server right here.
     */
    @Bean
    QdrantClient qdrantClient(QdrantProperties settings) {
        boolean checkServerVersion = false;
        QdrantGrpcClient.Builder connection = QdrantGrpcClient
                .newBuilder(settings.host(), settings.grpcPort(), settings.useTls(), checkServerVersion)
                .withTimeout(settings.timeout());
        if (StringUtils.hasText(settings.apiKey())) {
            connection.withApiKey(settings.apiKey());
        }
        return new QdrantClient(connection.build());
    }
}
