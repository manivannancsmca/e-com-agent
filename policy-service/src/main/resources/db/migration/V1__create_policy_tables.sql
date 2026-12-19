-- Policy & Knowledge schema.
--   policy_documents               one row per uploaded version of a policy document (metadata + lifecycle)
--   policy_chunks                  the searchable pieces of each version: text, embedding (pgvector) and
--                                  a full-text index for keyword matching
--   policy_document_status_history audit trail: which version was active, when, and who changed it

-- In Docker Compose the admin init script has already installed pgvector, so this line does nothing
-- (and the service login, which is not a superuser, is never asked to install it).
-- In tests it runs as the throwaway container's superuser and installs it.
CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE policy_documents (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    document_key      VARCHAR(80)  NOT NULL,
    title             VARCHAR(200) NOT NULL,
    category          VARCHAR(40)  NOT NULL,
    policy_type       VARCHAR(30)  NOT NULL,
    version           VARCHAR(20)  NOT NULL,
    status            VARCHAR(20)  NOT NULL,
    effective_from    DATE         NOT NULL,
    source_filename   VARCHAR(200) NOT NULL,
    source_format     VARCHAR(10)  NOT NULL,
    content_sha256    VARCHAR(64)  NOT NULL,
    size_bytes        BIGINT       NOT NULL,
    page_count        INT,
    chunk_count       INT          NOT NULL,
    embedding_model   VARCHAR(100) NOT NULL,
    ingested_by       VARCHAR(100) NOT NULL,
    ingested_at       TIMESTAMPTZ  NOT NULL,
    status_changed_by VARCHAR(100) NOT NULL,
    status_changed_at TIMESTAMPTZ  NOT NULL,
    superseded_by_id  BIGINT REFERENCES policy_documents (id),
    row_version       BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT uq_policy_documents_key_version UNIQUE (document_key, version),
    CONSTRAINT ck_policy_documents_status
        CHECK (status IN ('DRAFT', 'ACTIVE', 'SUPERSEDED', 'RETIRED')),
    CONSTRAINT ck_policy_documents_type
        CHECK (policy_type IN ('RETURNS', 'REFUNDS', 'WARRANTY', 'SHIPPING', 'NON_RETURNABLE', 'PRODUCT_SPECIFIC')),
    CONSTRAINT ck_policy_documents_format CHECK (source_format IN ('PDF', 'MARKDOWN'))
);

-- At most ONE active version of each document. The database enforces it, even for concurrent uploads.
CREATE UNIQUE INDEX uq_policy_documents_one_active ON policy_documents (document_key) WHERE status = 'ACTIVE';
CREATE INDEX ix_policy_documents_filters ON policy_documents (status, category, policy_type);

CREATE TABLE policy_chunks (
    id           BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    document_id  BIGINT       NOT NULL REFERENCES policy_documents (id),
    chunk_index  INT          NOT NULL,
    section_path VARCHAR(500) NOT NULL,
    page_number  INT,
    content      TEXT         NOT NULL,
    token_count  INT          NOT NULL,
    -- Keyword index: the words of the section heading and text, stemmed with the English dictionary.
    content_tsv  TSVECTOR GENERATED ALWAYS AS (to_tsvector('english', section_path || ' ' || content)) STORED,
    -- Meaning index: 768 numbers from the embedding model (nomic-embed-text v1.5).
    -- Changing the embedding model means a new migration AND re-ingesting every document.
    embedding    VECTOR(768)  NOT NULL,
    CONSTRAINT uq_policy_chunks_document_index UNIQUE (document_id, chunk_index)
);

-- Approximate nearest-neighbour index for cosine distance (the <=> operator).
CREATE INDEX ix_policy_chunks_embedding ON policy_chunks USING hnsw (embedding vector_cosine_ops);
CREATE INDEX ix_policy_chunks_content_tsv ON policy_chunks USING gin (content_tsv);
CREATE INDEX ix_policy_chunks_document ON policy_chunks (document_id);

CREATE TABLE policy_document_status_history (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    document_id BIGINT       NOT NULL REFERENCES policy_documents (id),
    from_status VARCHAR(20),
    to_status   VARCHAR(20)  NOT NULL,
    changed_by  VARCHAR(100) NOT NULL,
    changed_at  TIMESTAMPTZ  NOT NULL,
    reason      VARCHAR(300) NOT NULL
);
CREATE INDEX ix_policy_status_history_document ON policy_document_status_history (document_id, changed_at);
