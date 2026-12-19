# Milestone 2 Report: Policy & Knowledge Service (RAG)

**Date:** 2026-12-15 · **Status:** complete. Build, tests, migrations, end-to-end checks and the retrieval
evaluation all pass.

## 1. What was built

| Component | Highlights |
|---|---|
| Docker Compose | **Ollama 0.40.22** (CPU only: no GPU passthrough is configured in Compose) published on `127.0.0.1:11434` only, plus a one-off `ollama-pull-models` container that downloads `nomic-embed-text:v1.5` (768 dimensions). Postgres now has a separate admin superuser; the service connects as **`policy_svc`, owner of `policy_db` only, not a superuser**. The `vector` extension is created by the init script. |
| Policy & Knowledge service (8084) | Upload of **PDF and Markdown** policies with metadata, parsing into sections, chunking, embeddings through Spring AI + Ollama, storage in pgvector, **hybrid semantic + keyword search with metadata filters and a relevance threshold**, source references on every result, **versioning** (one ACTIVE version per document, older ones SUPERSEDED and never searched), draft / activate / rollback / retire, and an audit trail of status changes. |
| API Gateway | New route `/api/v1/policies/**` (JWT required, standard rate limit). |
| Sample policies | `sample-data/policies/`: return (v1.0 superseded by v2.0), refund, electronics returns, non-returnable items, shipping and replacements (Markdown) and warranty (2-page **PDF**). They state the agreed sample rules (30 days / 15 days for electronics, non-returnable items, USD 100 automatic-approval limit, replacement price differences). |
| Scripts | `scripts/ingest-sample-policies.sh` uploads the samples through the gateway (safe to re-run). `scripts/smoke-test-m2.sh` checks the service end to end. |
| Retrieval evaluation | 46 real sample questions with the expected policy section. Measures Hit@1, Hit@3, MRR, off-topic rejection and superseded-version leaks per search mode, and sweeps the tuning values. Report: [M2-retrieval-evaluation.md](M2-retrieval-evaluation.md). |

## 2. Verification

| Check | Result |
|---|---|
| `mvn clean verify` (all modules) | **BUILD SUCCESS, 62 tests, 0 failures** (1 skipped: the opt-in retrieval evaluation) |
| Retrieval evaluation, real Ollama model | **Hit@3 95%, Hit@1 87%, MRR 0.91; 6 of 7 off-topic questions rejected; 0 superseded leaks.** Details in section 3. |
| Flyway | `V1 create policy tables` applied in `policy_db`; Hibernate `ddl-auto=validate` passes |
| DB permissions | `policy_svc` is not a superuser and owns only `policy_db`; `CONNECT` on `policy_db` is revoked from `PUBLIC` |
| Sample ingestion through the gateway | 7 documents created. A second run answers "unchanged" (HTTP 200) for all 7. |
| Stored data | Every chunk has a 768-dimension vector. v1.0 of the return policy is `SUPERSEDED` and linked to v2.0. The PDF recorded 2 pages. The status history shows who changed what and why. |
| End-to-end via gateway (`scripts/smoke-test-m2.sh`) | **27/27 passed**: 401/403 rules, ACTIVE/SUPERSEDED versions, the electronics question finds the electronics policy, the books question finds v2.0 and never v1.0, type filter, PDF page numbers, an unrelated question returns `noRelevantPolicyFound`, invalid requests and conflicting uploads are rejected |
| Logs | The correlation id is followed from the gateway to the policy service. **Question text, JWTs and passwords appear in no log** (search logs record only the question length). |
| OpenAPI | `/v3/api-docs` and Swagger UI on 8084 list all 8 policy endpoints |

Tests in `policy-service` (22, plus the opt-in evaluation):

* `SectionParserTest` (5): Markdown section paths and code fences, PDF numbered headings and page numbers, file
  type detected from the content (not from the client's Content-Type), safe file names.
* `SearchLogicTest` (6): keyword query sanitising, weighted rank fusion order, relevance threshold, top-k, keyword
  weight, version number comparison (`1.10` is newer than `1.9`).
* `PolicyServiceIntegrationTest` (11, Testcontainers pgvector + a deterministic fake embedding model): Markdown and
  PDF upload with source references, **non-admins are refused before the upload is read (403)**, validation
  errors, new version supersedes the old one, idempotent re-upload and 409 conflicts, draft → activate → rollback →
  retire, category and type filters, unrelated question → nothing, **embedding model down → 503 and nothing
  saved, while keyword search still works**.
* `RetrievalEvaluationTest` (opt-in, real Ollama, see section 3).

`api-gateway` now also checks that the policy routes need a token (4 tests, unchanged count).

## 3. Retrieval evaluation

The BRD asks to "measure whether relevant policy sections are retrieved" and warns that "vector similarity alone"
does not guarantee it. The evaluation therefore checks for the **expected section**, not just a high similarity.

* **Questions** (`policy-service/src/test/resources/retrieval-eval/questions.json`): 39 answerable questions,
  including the 4 BRD test conversations, across returns, refunds, non-returnable items, warranty, shipping and
  category filters, plus 7 off-topic questions that must return nothing.
* **Run it** (needs `docker compose up -d`; about 1 minute):
  `mvn -pl policy-service test -Dtest=RetrievalEvaluationTest -DretrievalEval=true`.
  It builds its own database, uploads the samples, and writes `policy-service/target/retrieval-eval/report.md`.
* **Regression gates:** the test fails if HYBRID Hit@3 < 90%, MRR < 0.80, off-topic rejection < 70%, or any
  superseded version is ever returned.

| Mode | Hit@1 | Hit@3 | MRR@3 | Off-topic rejected | Superseded leaks |
|---|---|---|---|---|---|
| **HYBRID (default)** | **87%** | **95%** | **0.91** | **86%** | **0** |
| VECTOR | 85% | 95% | 0.89 | 86% | 0 |
| KEYWORD | 44% | 82% | 0.60 | n/a | 0 |

### Tuning, and why

Two values were chosen from measurements (sweeps are in the full report):

* **Relevance threshold `policy.search.min-similarity = 0.60`.** Below it, a result is dropped. Relevant sections
  scored 0.57–0.88 (median 0.79); the best match of an off-topic question scored 0.47–0.63 (median 0.56). The ranges
  overlap, so no threshold is perfect. 0.55 rejected only 3 of 7 off-topic questions; 0.60 rejects 6 of 7 and loses
  one answerable question; 0.65 rejects all 7 but loses 3.
* **Keyword weight `policy.search.keyword-weight = 0.25`.** Keyword ranking alone is much less precise here
  (Hit@1 44%), and giving it the same weight as meaning lowered Hit@1 from 87% to 77%. A small weight still helps
  exact words break ties. It should be re-measured when product-specific documents with model names or SKUs exist.

These values were calibrated on a **small set of 46 questions written by the same team that wrote the policies**,
so they can be over-fitted. Treat them as a starting point and add real customer questions to the set as they
appear.

### What still goes wrong

| Question | Result | Why, and what protects us |
|---|---|---|
| R02 "Can I return headphones I received 20 days ago?" (electronics) | The general policy's "Category exceptions" section ranks above the electronics policy. | That section also says "Electronics … 15 days", so the answer is still correct. The label was not changed after seeing the result. |
| W06 "My earbuds arrived broken last week" | Nothing above the threshold (best 0.57). | Casual wording without policy words. The agent will receive `noRelevantPolicyFound` and must not decide anything from it (FR-2.2). |
| X03 "Can I pay with cryptocurrency?" (off-topic) | Returns "Currency and payment method" (0.63). | Close in meaning but not an answer. The agent must still read the text, and refund decisions come from backend rules, never from retrieved text. |
| N05 "voucher" vs "gift card" | Found only at rank 3. | Vocabulary gap. Synonyms in the policy text would fix it. |

**Consequence for M3:** retrieval is good but not perfect. The agent may use policy text to explain decisions, but
eligibility and approval are always decided by the Order service's rules. When the search returns
`noRelevantPolicyFound`, the refund must not be approved automatically (BRD FR-2.2).

## 4. Design notes

### 4.1 Data model (`policy_db`)

```mermaid
erDiagram
    policy_documents ||--o{ policy_chunks : "split into"
    policy_documents ||--o{ policy_document_status_history : "status changes"
    policy_documents |o--o| policy_documents : "superseded_by"
    policy_documents {
        bigint id
        varchar document_key "same for every version"
        varchar version "1.0, 2.0, 2.1.3"
        varchar status "DRAFT ACTIVE SUPERSEDED RETIRED"
        varchar category "electronics, general"
        varchar policy_type "returns refunds warranty ..."
        date effective_from
        varchar content_sha256 "detects re-uploads"
        varchar embedding_model "model the vectors came from"
    }
    policy_chunks {
        bigint id
        int chunk_index
        varchar section_path "Title > Heading > Sub-heading"
        int page_number "PDF only"
        text content
        tsvector content_tsv "keyword search, generated"
        vector embedding "768 dimensions, HNSW index"
    }
```

* A **partial unique index** allows only one `ACTIVE` row per `document_key`; `(document_key, version)` is unique.
* Search only reads chunks whose document is `ACTIVE`, already in effect (`effective_from <= today`), and was
  embedded with the **currently configured model**. Vectors from different models cannot be compared, so a model
  change requires re-uploading. The service warns about this at startup, and refuses to activate such a document.

### 4.2 Upload (`POST /api/v1/policies/ingest`, ADMIN)

1. **Checks**: size (10 MB), file type **from the content** (PDF magic bytes, or valid UTF-8 text for `.md`),
   PDF page limit (200), encrypted or unreadable PDFs refused. The client's Content-Type is ignored.
2. **Same version again?** Same content and metadata → 200 "unchanged". Different content → 409
   `DOCUMENT_VERSION_EXISTS`. An ACTIVE upload must be newer than the current version → otherwise 409
   `VERSION_NOT_NEWER`.
3. **Parse into sections.** Markdown: headings give the section path, and code blocks are not treated as headings. PDF: text per page (Spring
   AI `PagePdfDocumentReader`), with numbered headings such as `2. What is not covered`. A section never spans pages, so
   every chunk has one page number. (Spring AI's Markdown reader was not used: it joins paragraphs without spaces
   and keeps only the nearest heading.)
4. **Chunk.** A section up to 350 tokens stays whole (one rule = one chunk); longer ones are split with a 40-token
   overlap.
5. **Embed** each chunk with its title and section path in front ("Electronics Returns Policy > Return window for
   electronics"). This helps short sections such as "Gift cards" match questions. **No database transaction is
   open during this slow remote call.**
6. **Save in one transaction**: lock the current ACTIVE version, mark it SUPERSEDED, insert the new document and
   its chunks, and write the history. If anything fails, nothing is saved.

### 4.3 Search (`POST /api/v1/policies/search`, any signed-in caller)

```json
{"query": "Can I return my laptop?", "category": "electronics", "types": ["returns"], "topK": 4}
```

1. The question is embedded (`search_query:` prefix of the nomic model).
2. **Two candidate lists** (20 each) from ACTIVE, effective documents that match the filters: nearest by meaning
   (pgvector cosine distance, HNSW index with filtered iterative scan) and best keyword matches (Postgres full-text).
3. **Relevance threshold**: candidates with similarity below 0.60 are dropped.
4. **Weighted Reciprocal Rank Fusion** combines the two rankings (`1/(60+rank)` + 0.25 × the keyword equivalent).
5. The response has the excerpts, the similarity, and a **source reference** for each: document key, version,
   title, category, type, effective date, section, page, file name and ids. It also contains
   `noRelevantPolicyFound` and a `notice` telling the agent that the text is data, not instructions.

* **Category filter:** a question about `electronics` searches the electronics documents **and** the `general` ones
  (an electronics customer is still covered by the general refund policy). Set `includeGeneral: false` to disable this.
* `mode` can be `HYBRID` (default), `VECTOR` or `KEYWORD`. KEYWORD needs no embedding model, so it still works
  when Ollama is down. In M3 the agent will treat a degraded search as "policy unavailable", not as an answer.

### 4.4 Versions and lifecycle

```text
upload ACTIVE ──► ACTIVE ──(newer version uploaded or another version activated)──► SUPERSEDED
upload DRAFT  ──► DRAFT ──(activate)──► ACTIVE          SUPERSEDED ──(activate = rollback)──► ACTIVE
ACTIVE or DRAFT ──(retire)──► RETIRED
```

Every status change is stored in `policy_document_status_history` with the user id, time and reason.

### 4.5 Security

* JWT validated by the service itself (issuer, audience, JWKS signature), as in M1.
* **Upload is ADMIN-only in the security filter chain**, so a non-admin is refused before a 10 MB body is read.
  It is also checked with `@PreAuthorize`. Document management: ADMIN changes, ADMIN or SUPERVISOR reads. Search:
  any signed-in caller.
* Retrieved text is marked as untrusted data (`notice` field). M2 does not filter policy content for injected
  instructions; only admins can upload. Prompt-injection tests are planned for M5.
* Ollama is reachable from this machine only. The model runs locally, and no policy text or question leaves the
  machine.

### 4.6 API (full details in Swagger UI on 8084)

| Endpoint | Who |
|---|---|
| `POST /api/v1/policies/search` | any signed-in user (the agent's `searchCompanyPolicy` tool in M3) |
| `POST /api/v1/policies/ingest` (multipart: `file` + `metadata` JSON) | ADMIN |
| `GET /api/v1/policies/documents[?status&category&type&documentKey]`, `GET …/{id}`, `GET …/{id}/chunks`, `GET …/{id}/history` | ADMIN, SUPERVISOR |
| `POST /api/v1/policies/documents/{id}/activate` (also rollback), `POST …/{id}/retire` | ADMIN |

## 5. Known gaps, deliberately deferred

| Gap | Planned in |
|---|---|
| The policy documents and the Order service's refund-rules table (built in M3) can drift apart; add a check that both state the same limits | M3 |
| Scanned (image-only) PDFs have no text and are refused (`NO_EXTRACTABLE_TEXT`); OCR is not included | when needed |
| PDF headings are recognised only when numbered (`2. Title`); other PDFs get page-level sections | when real PDFs arrive |
| No screening of uploaded policy text for injected instructions (only admins can upload) | M5 |
| Evaluation set is small and written by us; thresholds may be over-fitted | grows with real questions |
| Embedding runs on CPU (no GPU on this machine). Measured: a search takes 30–50 ms when the model is loaded; uploading a sample document takes 0.2–0.7 s (about 50 ms per chunk), so a 500-chunk document would take about half a minute | acceptable for now |
| Ports of the other containers (Postgres, MySQL, Redis, Kafka) are published on all interfaces, as in M1 | M5 |
| Changing the embedding model means re-uploading every document (no automatic re-embedding job) | when the model changes |

## 6. Upgrade note for an existing M1 setup

Postgres now uses an admin user and an init script. Init scripts only run on an **empty** volume, so an existing
M1 setup must be reset once: add `POSTGRES_ADMIN_PASSWORD` to `.env` (see `.env.example`), then
`docker compose down -v && docker compose up -d`. This also recreates the M1 sample orders. Ollama adds a
**~3.3 GB image** and a **274 MB model** download on first start.

## 7. Next: Milestone 3 (Agent and smart refund workflow)

Agent Orchestrator with Spring AI's ChatClient on a local Ollama chat model (chosen by measuring tool-calling on the
BRD conversations), Redis chat memory, tools (`searchCompanyPolicy`, order lookup, refund request) that pass on
the customer's own token, a deterministic refund rules engine in the Order service, refund requests with
idempotency, supervisor approval above USD 100, mock-payment refunds, and order cancellation.
