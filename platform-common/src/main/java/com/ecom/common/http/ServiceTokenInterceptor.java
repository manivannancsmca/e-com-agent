package com.ecom.common.http;

import java.io.IOException;

import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;

import com.ecom.common.security.ServiceTokenClient;

/**
 * Authenticates outgoing calls as THIS service (role SERVICE), not as the end user.
 * Use it only for machine operations such as stock reservations; customer data reads should relay the
 * customer's own token so the owning service can enforce ownership.
 */
public class ServiceTokenInterceptor implements ClientHttpRequestInterceptor {

    private final ServiceTokenClient tokenClient;

    public ServiceTokenInterceptor(ServiceTokenClient tokenClient) {
        this.tokenClient = tokenClient;
    }

    @Override
    public ClientHttpResponse intercept(HttpRequest request, byte[] body, ClientHttpRequestExecution execution)
            throws IOException {
        request.getHeaders().setBearerAuth(tokenClient.getToken());
        return execution.execute(request, body);
    }
}
