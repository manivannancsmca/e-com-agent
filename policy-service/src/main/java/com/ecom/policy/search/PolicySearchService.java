package com.ecom.policy.search;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.ecom.policy.chunk.PolicyChunkRepository;
import com.ecom.policy.chunk.PolicyChunkRepository.Candidate;
import com.ecom.policy.chunk.PolicyChunkRepository.ChunkHit;
import com.ecom.policy.chunk.PolicyChunkRepository.SearchFilter;
import com.ecom.policy.config.PolicyProperties;
import com.ecom.policy.document.PolicyCategory;
import com.ecom.policy.document.PolicyType;
import com.ecom.policy.embedding.PolicyEmbedder;
import com.ecom.policy.search.ResultFusion.FusedResult;
import com.ecom.policy.search.SearchDtos.AppliedFilters;
import com.ecom.policy.search.SearchDtos.PolicySearchRequest;
import com.ecom.policy.search.SearchDtos.PolicySearchResponse;
import com.ecom.policy.search.SearchDtos.PolicySearchResult;
import com.ecom.policy.search.SearchDtos.SourceReference;

/**
 * Answers "which policy text is relevant to this question?" with source references.
 *
 * <p>Steps: embed the question (outside any database transaction), collect candidates by meaning and by
 * keywords from ACTIVE policies matching the filters, fuse the two lists, drop results that are not similar
 * enough to the question, return the best few. See {@link ResultFusion} for the ranking rules.
 */
@Service
public class PolicySearchService {

    private static final Logger log = LoggerFactory.getLogger(PolicySearchService.class);

    private final PolicyChunkRepository chunks;
    private final PolicyEmbedder embedder;
    private final PolicyProperties.Search settings;
    private final TransactionTemplate readOnlyTransaction;
    private final Clock clock;

    public PolicySearchService(PolicyChunkRepository chunks, PolicyEmbedder embedder, PolicyProperties properties,
            PlatformTransactionManager transactionManager, Clock clock) {
        this.chunks = chunks;
        this.embedder = embedder;
        this.settings = properties.search();
        this.readOnlyTransaction = new TransactionTemplate(transactionManager);
        this.readOnlyTransaction.setReadOnly(true);
        this.clock = clock;
    }

    public PolicySearchResponse search(PolicySearchRequest request) {
        return search(request, new SearchTuning(settings.minSimilarity(), settings.keywordWeight()));
    }

    /**
     * Same search with other ranking settings. Only the retrieval evaluation uses this, to measure how the
     * settings trade missed answers against irrelevant results.
     */
    public PolicySearchResponse search(PolicySearchRequest request, SearchTuning tuning) {
        long started = System.nanoTime();
        SearchMode mode = request.mode() == null ? SearchMode.HYBRID : request.mode();
        int topK = Math.min(request.topK() == null ? settings.defaultTopK() : request.topK(), settings.maxTopK());
        List<String> categories = categoriesToSearch(request);
        List<PolicyType> types = request.types() == null ? List.of()
                : request.types().stream().distinct().map(PolicyType::fromCode).toList();
        SearchFilter filter = new SearchFilter(LocalDate.now(clock), embedder.modelName(), categories, types);

        // The slow model call happens before any database connection is taken.
        String questionVector = mode == SearchMode.KEYWORD ? null : embedder.embedQuery(request.query());
        String keywordQuery = mode == SearchMode.VECTOR ? null : KeywordQuery.anyOf(request.query());

        List<PolicySearchResult> results = readOnlyTransaction.execute(tx -> {
            List<Candidate> byMeaning = List.of();
            if (questionVector != null) {
                chunks.useFilteredVectorScan();
                byMeaning = chunks.nearestByMeaning(questionVector, filter, settings.candidatePoolSize());
            }
            List<Candidate> byKeywords = keywordQuery == null ? List.of()
                    : chunks.bestKeywordMatches(keywordQuery, filter, settings.candidatePoolSize());

            Set<Long> candidateIds = new LinkedHashSet<>();
            byMeaning.forEach(candidate -> candidateIds.add(candidate.chunkId()));
            byKeywords.forEach(candidate -> candidateIds.add(candidate.chunkId()));
            Map<Long, ChunkHit> hits = new HashMap<>();
            chunks.load(candidateIds, questionVector).forEach(hit -> hits.put(hit.chunkId(), hit));
            Map<Long, Double> similarities = new HashMap<>();
            hits.values().stream()
                    .filter(hit -> hit.similarity() != null)
                    .forEach(hit -> similarities.put(hit.chunkId(), hit.similarity()));

            List<FusedResult> ranked = ResultFusion.fuse(mode, byMeaning, byKeywords, similarities, tuning,
                    settings.rrfK(), topK);
            List<PolicySearchResult> found = new ArrayList<>();
            for (FusedResult result : ranked) {
                found.add(toResult(found.size() + 1, result, hits.get(result.chunkId())));
            }
            return found;
        });

        log.info("Policy search mode={} categories={} types={} questionLength={} results={} in {} ms",
                mode, categories, types, request.query().length(), results.size(),
                (System.nanoTime() - started) / 1_000_000);
        AppliedFilters applied = new AppliedFilters(categories, types, "ACTIVE",
                mode == SearchMode.KEYWORD ? null : tuning.minSimilarity());
        return new PolicySearchResponse(request.query(), mode, applied, results.isEmpty(), results,
                SearchDtos.NOTICE);
    }

    /** A category search also covers the policies that apply to every product, unless told otherwise. */
    private static List<String> categoriesToSearch(PolicySearchRequest request) {
        if (request.category() == null) {
            return List.of();
        }
        boolean includeGeneral = request.includeGeneral() == null || request.includeGeneral();
        if (!includeGeneral || request.category().equals(PolicyCategory.GENERAL)) {
            return List.of(request.category());
        }
        return List.of(request.category(), PolicyCategory.GENERAL);
    }

    private static PolicySearchResult toResult(int rank, FusedResult result, ChunkHit hit) {
        SourceReference source = new SourceReference(hit.documentKey(), hit.version(), hit.title(), hit.category(),
                hit.type(), hit.effectiveFrom(), hit.sectionPath(), hit.pageNumber(), hit.sourceFilename(),
                hit.documentId(), hit.chunkId(), hit.chunkIndex());
        return new PolicySearchResult(rank, hit.content(), result.similarity(), result.score(), result.vectorRank(),
                result.keywordRank(), source);
    }
}
