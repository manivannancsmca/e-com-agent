package com.ecom.policy.search;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.ecom.policy.search.SearchDtos.PolicySearchRequest;
import com.ecom.policy.search.SearchDtos.PolicySearchResponse;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;

/**
 * Policy search for any signed-in caller: customers, staff and (from M3) the agent service, which uses it
 * as its {@code searchCompanyPolicy} tool. POST is used because the question can be long and should not end
 * up in URLs and access logs.
 */
@RestController
@RequestMapping("/api/v1/policies")
public class PolicySearchController {

    private final PolicySearchService searchService;

    public PolicySearchController(PolicySearchService searchService) {
        this.searchService = searchService;
    }

    @Operation(summary = "Find the active policy text relevant to a question, with source references")
    @PostMapping("/search")
    public PolicySearchResponse search(@Valid @RequestBody PolicySearchRequest request) {
        return searchService.search(request);
    }
}
