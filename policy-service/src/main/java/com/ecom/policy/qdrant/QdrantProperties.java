package com.ecom.policy.qdrant;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * How to reach Qdrant ({@code policy.qdrant.*} in application.yml).
 *
 * @param host         server name, without {@code http://}
 * @param grpcPort     the gRPC port (6334). The Java client does not use the REST port 6333
 * @param apiKey       sent with every call; empty when the server asks for no key
 * @param useTls       true for a server with HTTPS, such as Qdrant Cloud
 * @param collection   name of the collection that holds the policy vectors
 * @param timeout      how long one call may take
 * @param autoSync     keep Qdrant in step by itself, see {@link QdrantAutoSync}
 * @param syncInterval time between two regular checks of the automatic sync
 */
@ConfigurationProperties("policy.qdrant")
public record QdrantProperties(String host, int grpcPort, String apiKey, boolean useTls, String collection,
        Duration timeout, boolean autoSync, Duration syncInterval) {
}
