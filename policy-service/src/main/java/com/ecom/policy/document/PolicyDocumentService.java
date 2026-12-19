package com.ecom.policy.document;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ecom.common.exception.BusinessRuleException;
import com.ecom.common.exception.NotFoundException;
import com.ecom.common.security.CurrentUser;
import com.ecom.common.web.PageResponse;
import com.ecom.policy.chunk.PolicyChunkRepository;
import com.ecom.policy.document.PolicyDocumentDtos.ChunkResponse;
import com.ecom.policy.document.PolicyDocumentDtos.PolicyDocumentResponse;
import com.ecom.policy.document.PolicyDocumentDtos.StatusChangeResponse;
import com.ecom.policy.embedding.PolicyEmbedder;

/** Viewing documents and changing their status by hand (activate, roll back, retire). */
@Service
public class PolicyDocumentService {

    private final PolicyDocumentRepository documents;
    private final PolicyStatusChangeRepository statusHistory;
    private final PolicyChunkRepository chunks;
    private final PolicyEmbedder embedder;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    public PolicyDocumentService(PolicyDocumentRepository documents, PolicyStatusChangeRepository statusHistory,
            PolicyChunkRepository chunks, PolicyEmbedder embedder, ApplicationEventPublisher events, Clock clock) {
        this.documents = documents;
        this.statusHistory = statusHistory;
        this.chunks = chunks;
        this.embedder = embedder;
        this.events = events;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public PageResponse<PolicyDocumentResponse> list(PolicyStatus status, String category, String typeCode,
            String documentKey, int page, int size) {
        PolicyType type = typeCode == null ? null : PolicyType.fromCode(typeCode);
        PageRequest pageRequest = PageRequest.of(page, size,
                Sort.by(Sort.Order.asc("documentKey"), Sort.Order.desc("id")));
        return PageResponse.from(documents.search(status, category, type, documentKey, pageRequest),
                PolicyDocumentResponse::from);
    }

    @Transactional(readOnly = true)
    public PolicyDocumentResponse get(long id) {
        return PolicyDocumentResponse.from(find(id));
    }

    @Transactional(readOnly = true)
    public List<ChunkResponse> chunks(long id) {
        find(id);
        return chunks.findByDocument(id).stream().map(ChunkResponse::from).toList();
    }

    @Transactional(readOnly = true)
    public List<StatusChangeResponse> history(long id) {
        find(id);
        return statusHistory.findByDocumentIdOrderByChangedAtAscIdAsc(id).stream()
                .map(StatusChangeResponse::from)
                .toList();
    }

    /**
     * Makes a DRAFT, SUPERSEDED or RETIRED version the active one. Used to publish a reviewed draft or to
     * roll back to an earlier version. The currently active version, if any, becomes SUPERSEDED.
     */
    @Transactional
    public PolicyDocumentResponse activate(long id, String reason, CurrentUser user) {
        PolicyDocument target = documents.findByIdForUpdate(id).orElseThrow(() -> notFound(id));
        Instant now = clock.instant();
        target.requireActivatable(LocalDate.now(clock));
        if (!target.getEmbeddingModel().equals(embedder.modelName())) {
            throw new BusinessRuleException("EMBEDDING_MODEL_MISMATCH", "This version was embedded with '"
                    + target.getEmbeddingModel() + "' but searches use '" + embedder.modelName()
                    + "'. Upload it again so it can be found.");
        }

        // Only one ACTIVE version per document: retire the current one first (see IngestionService).
        documents.findForUpdate(target.getDocumentKey(), PolicyStatus.ACTIVE).ifPresent(current -> {
            current.supersede(user.subject(), now);
            current.linkReplacement(target.getId());
            documents.flush();
            statusHistory.save(new PolicyStatusChange(current.getId(), PolicyStatus.ACTIVE,
                    PolicyStatus.SUPERSEDED, user.subject(), now, "Replaced by version " + target.getVersion()));
        });

        PolicyStatus from = target.getStatus();
        target.activate(user.subject(), now, LocalDate.now(clock));
        statusHistory.save(new PolicyStatusChange(target.getId(), from, PolicyStatus.ACTIVE, user.subject(), now,
                reason == null || reason.isBlank() ? "Activated by an administrator" : reason));
        publishChange(target);
        return PolicyDocumentResponse.from(target);
    }

    /** Withdraws a version without a replacement: from now on it is never returned by searches. */
    @Transactional
    public PolicyDocumentResponse retire(long id, String reason, CurrentUser user) {
        PolicyDocument target = documents.findByIdForUpdate(id).orElseThrow(() -> notFound(id));
        Instant now = clock.instant();
        PolicyStatus from = target.getStatus();
        target.retire(user.subject(), now);
        statusHistory.save(new PolicyStatusChange(target.getId(), from, PolicyStatus.RETIRED, user.subject(), now,
                reason == null || reason.isBlank() ? "Retired by an administrator" : reason));
        publishChange(target);
        return PolicyDocumentResponse.from(target);
    }

    /** Tells listeners (such as the Qdrant copy) once this transaction is committed. */
    private void publishChange(PolicyDocument document) {
        events.publishEvent(new PolicyChanged(document.getId(), document.getDocumentKey(), document.getVersion(),
                document.getStatus()));
    }

    private PolicyDocument find(long id) {
        return documents.findById(id).orElseThrow(() -> notFound(id));
    }

    private static NotFoundException notFound(long id) {
        return new NotFoundException("POLICY_DOCUMENT_NOT_FOUND", "Policy document " + id + " does not exist.");
    }
}
