package com.ecom.agent.downstream;

import com.ecom.agent.downstream.DownstreamDtos.PolicySearchResponse;

/** The company policies in the Policy &amp; Knowledge service (only ACTIVE versions are searched). */
public interface PolicyApi {

    /** @param category a product category code such as {@code electronics}, or null to search every policy */
    ApiResult<PolicySearchResponse> search(String accessToken, String query, String category);
}
