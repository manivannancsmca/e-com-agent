package com.ecom.policy.ingest;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.ecom.common.exception.BusinessRuleException;
import com.ecom.common.exception.ConflictException;
import com.ecom.common.exception.InvalidRequestException;
import com.ecom.common.security.CurrentUser;
import com.ecom.policy.chunk.ChunkDraft;
import com.ecom.policy.chunk.PolicyChunkRepository;
import com.ecom.policy.config.PolicyProperties;
import com.ecom.policy.document.PolicyChanged;
import com.ecom.policy.document.PolicyDocument;
import com.ecom.policy.document.PolicyDocumentDtos.PolicyDocumentResponse;
import com.ecom.policy.document.PolicyDocumentRepository;
import com.ecom.policy.document.PolicyStatus;
import com.ecom.policy.document.PolicyStatusChange;
import com.ecom.policy.document.PolicyStatusChangeRepository;
import com.ecom.policy.document.PolicyType;
import com.ecom.policy.document.PolicyVersion;
import com.ecom.policy.document.SourceFormat;
import com.ecom.policy.embedding.PolicyEmbedder;
import com.ecom.policy.ingest.IngestionDtos.IngestMetadata;
import com.ecom.policy.ingest.IngestionDtos.IngestResponse;
import com.ecom.policy.ingest.PolicyDocumentParser.ParsedDocument;

/**
 * Uploading a policy document:
 * <ol>
 *   <li>check the file (real PDF or UTF-8 Markdown, size) and the version rules;</li>
 *   <li>parse it into sections and cut the sections into chunks;</li>
 *   <li>embed the chunks with the local model (no database transaction is open during this slow call);</li>
 *   <li>in ONE transaction: save the document and its chunks and, for an ACTIVE upload, mark the
 *       previously active version SUPERSEDED. Either everything is saved or nothing is.</li>
 * </ol>
 * Uploading the same file again as the same version changes nothing and returns the existing document,
 * so a retried request is harmless.
 */
@Service
public class IngestionService {

    private static final Logger log = LoggerFactory.getLogger(IngestionService.class);

    private final PolicyDocumentRepository documents;
    private final PolicyStatusChangeRepository statusHistory;
    private final PolicyChunkRepository chunks;
    private final PolicyDocumentParser parser;
    private final PolicyChunker chunker;
    private final PolicyEmbedder embedder;
    private final PolicyProperties.Ingestion limits;
    private final TransactionTemplate transaction;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    public IngestionService(PolicyDocumentRepository documents, PolicyStatusChangeRepository statusHistory,
            PolicyChunkRepository chunks, PolicyDocumentParser parser, PolicyChunker chunker,
            PolicyEmbedder embedder, PolicyProperties properties, PlatformTransactionManager transactionManager,
            ApplicationEventPublisher events, Clock clock) {
        this.documents = documents;
        this.statusHistory = statusHistory;
        this.chunks = chunks;
        this.parser = parser;
        this.chunker = chunker;
        this.embedder = embedder;
        this.limits = properties.ingestion();
        this.transaction = new TransactionTemplate(transactionManager);
        this.events = events;
        this.clock = clock;
    }

    public IngestResponse ingest(byte[] content, String originalFilename, IngestMetadata metadata, CurrentUser user) {
        long started = System.nanoTime();
        if (content.length == 0) {
            throw new InvalidRequestException("EMPTY_FILE", "The uploaded file is empty.");
        }
        if (content.length > limits.maxFileSize().toBytes()) {
            throw new InvalidRequestException("FILE_TOO_LARGE",
                    "The file is larger than " + limits.maxFileSize().toMegabytes() + " MB.");
        }
        String filename = safeFilename(originalFilename);
        SourceFormat format = DocumentFormatDetector.detect(filename, content);
        PolicyType type = PolicyType.fromCode(metadata.type());
        PolicyStatus status = PolicyStatus.valueOf(metadata.status());
        LocalDate today = LocalDate.now(clock);
        LocalDate effectiveFrom = metadata.effectiveFrom() != null ? metadata.effectiveFrom() : today;
        if (status == PolicyStatus.ACTIVE && effectiveFrom.isAfter(today)) {
            throw new BusinessRuleException("FUTURE_EFFECTIVE_DATE", "An ACTIVE policy must already be in "
                    + "effect. Upload it as DRAFT and activate it on " + effectiveFrom + ".");
        }
        String sha256 = sha256(content);

        // 1. This version was uploaded before: a harmless retry, or a mistake.
        Optional<PolicyDocument> existing =
                documents.findByDocumentKeyAndVersion(metadata.documentKey(), metadata.version());
        if (existing.isPresent()) {
            return replayOrConflict(existing.get(), sha256, metadata, type);
        }
        // 2. Fail fast before the slow steps; checked again inside the transaction.
        if (status == PolicyStatus.ACTIVE) {
            documents.findByDocumentKeyAndStatus(metadata.documentKey(), PolicyStatus.ACTIVE)
                    .ifPresent(active -> requireNewer(metadata.version(), active));
        }

        // 3. Parse, chunk and embed.
        ParsedDocument parsed = parser.parse(content, format, filename, metadata.title());
        List<ChunkDraft> drafts = chunker.chunk(parsed.sections());
        if (drafts.isEmpty()) {
            throw new InvalidRequestException("NO_EXTRACTABLE_TEXT", "No text could be extracted from the "
                    + "document. Scanned PDFs (images of text) are not supported.");
        }
        if (drafts.size() > limits.maxChunks()) {
            throw new InvalidRequestException("DOCUMENT_TOO_LARGE", "The document produced " + drafts.size()
                    + " chunks; at most " + limits.maxChunks() + " are accepted. Split it into smaller documents.");
        }
        List<String> vectors = embedder.embedChunks(metadata.title(), drafts);

        // 4. Save everything at once.
        PolicyDocument.StoredFile file =
                new PolicyDocument.StoredFile(filename, format, sha256, content.length, parsed.pageCount());
        IngestResponse response = transaction.execute(tx -> save(metadata, type, status, effectiveFrom, file,
                drafts, vectors, user));

        log.info("Ingested policy {} v{} as {}: {} chunks from {} ({} bytes) in {} ms",
                metadata.documentKey(), metadata.version(), status, drafts.size(), format, content.length,
                (System.nanoTime() - started) / 1_000_000);
        return response;
    }

    private IngestResponse save(IngestMetadata metadata, PolicyType type, PolicyStatus status,
            LocalDate effectiveFrom, PolicyDocument.StoredFile file, List<ChunkDraft> drafts, List<String> vectors,
            CurrentUser user) {
        Instant now = clock.instant();
        String changedBy = user.subject();
        if (documents.findByDocumentKeyAndVersion(metadata.documentKey(), metadata.version()).isPresent()) {
            throw versionExists(metadata); // uploaded concurrently by another request
        }

        // The current active version (locked) must stop being active BEFORE the new one is inserted:
        // the database allows only one ACTIVE version per document key.
        PolicyDocument previous = null;
        if (status == PolicyStatus.ACTIVE) {
            previous = documents.findForUpdate(metadata.documentKey(), PolicyStatus.ACTIVE).orElse(null);
            if (previous != null) {
                requireNewer(metadata.version(), previous);
                previous.supersede(changedBy, now);
                documents.flush();
            }
        }

        PolicyDocument document = documents.save(new PolicyDocument(metadata.documentKey(), metadata.title(),
                metadata.category(), type, metadata.version(), status, effectiveFrom, file, drafts.size(),
                embedder.modelName(), changedBy, now));
        statusHistory.save(new PolicyStatusChange(document.getId(), null, status, changedBy, now,
                "Uploaded " + file.filename()));
        if (previous != null) {
            previous.linkReplacement(document.getId());
            statusHistory.save(new PolicyStatusChange(previous.getId(), PolicyStatus.ACTIVE,
                    PolicyStatus.SUPERSEDED, changedBy, now, "Replaced by version " + metadata.version()));
        }
        chunks.insertAll(document.getId(), drafts, vectors);
        events.publishEvent(new PolicyChanged(document.getId(), metadata.documentKey(), metadata.version(), status));
        return new IngestResponse(true, previous == null ? null : previous.getId(),
                PolicyDocumentResponse.from(document));
    }

    /** Same file, same metadata: return what is stored. Anything else under the same version: refuse. */
    private IngestResponse replayOrConflict(PolicyDocument existing, String sha256, IngestMetadata metadata,
            PolicyType type) {
        boolean sameUpload = existing.getContentSha256().equals(sha256)
                && existing.getTitle().equals(metadata.title())
                && existing.getCategory().equals(metadata.category())
                && existing.getPolicyType() == type;
        if (!sameUpload) {
            throw versionExists(metadata);
        }
        return new IngestResponse(false, null, PolicyDocumentResponse.from(existing));
    }

    private static void requireNewer(String version, PolicyDocument active) {
        if (PolicyVersion.compare(version, active.getVersion()) <= 0) {
            throw new ConflictException("VERSION_NOT_NEWER", "Version " + version + " is not newer than the "
                    + "active version " + active.getVersion() + ". Upload it as DRAFT, or activate an existing "
                    + "version explicitly.");
        }
    }

    private static ConflictException versionExists(IngestMetadata metadata) {
        return new ConflictException("DOCUMENT_VERSION_EXISTS", "Version " + metadata.version() + " of '"
                + metadata.documentKey() + "' already exists with different content or metadata. "
                + "Upload the change as a new version.");
    }

    /** Keeps only the last path segment and safe characters; the name is shown in source references. */
    static String safeFilename(String originalFilename) {
        String name = originalFilename == null ? "" : originalFilename.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1).replaceAll("[^A-Za-z0-9._-]", "_");
        if (name.replace(".", "").replace("_", "").isEmpty()) {
            name = "document";
        }
        return name.length() > 200 ? name.substring(name.length() - 200) : name;
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is always available in the JDK", e);
        }
    }
}
