package com.ecom.agent.downstream;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import com.ecom.agent.downstream.DownstreamDtos.PolicySearchRequest;
import com.ecom.agent.downstream.DownstreamDtos.PolicySearchResponse;

/** {@link PolicyApi} over HTTP. */
@Component
public class PolicyApiClient implements PolicyApi {

    /** A few excerpts are enough to answer and keep the model's context small. */
    private static final int RESULTS = 3;

    private final RestClient restClient;
    private final DownstreamCall call;

    public PolicyApiClient(@Qualifier("policyRestClient") RestClient restClient, DownstreamCall call) {
        this.restClient = restClient;
        this.call = call;
    }

    @Override
    public ApiResult<PolicySearchResponse> search(String accessToken, String query, String category) {
        // A search changes nothing, so it is safe to repeat.
        return call.runSafeToRepeat(Downstream.POLICY, () -> restClient.post()
                .uri("/api/v1/policies/search")
                .headers(headers -> headers.setBearerAuth(accessToken))
                .contentType(MediaType.APPLICATION_JSON)
                .body(new PolicySearchRequest(query, category, RESULTS))
                .retrieve()
                .body(PolicySearchResponse.class));
    }
}
