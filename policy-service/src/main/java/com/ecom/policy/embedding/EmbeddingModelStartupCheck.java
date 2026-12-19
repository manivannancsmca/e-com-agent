package com.ecom.policy.embedding;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import com.ecom.policy.document.PolicyDocumentRepository;
import com.ecom.policy.document.PolicyStatus;

/**
 * Vectors from different embedding models cannot be compared. Search therefore ignores documents embedded
 * with another model; this check makes that visible at startup instead of letting policies silently vanish.
 */
@Component
class EmbeddingModelStartupCheck implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(EmbeddingModelStartupCheck.class);

    private final PolicyDocumentRepository documents;
    private final PolicyEmbedder embedder;

    EmbeddingModelStartupCheck(PolicyDocumentRepository documents, PolicyEmbedder embedder) {
        this.documents = documents;
        this.embedder = embedder;
    }

    @Override
    public void run(ApplicationArguments args) {
        long stale = documents.countByStatusAndEmbeddingModelNot(PolicyStatus.ACTIVE, embedder.modelName());
        if (stale > 0) {
            log.warn("{} active policy document(s) were embedded with another model than '{}' and are NOT "
                    + "searchable. Upload them again.", stale, embedder.modelName());
        }
    }
}
