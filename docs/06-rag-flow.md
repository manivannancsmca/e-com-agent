# 6. RAG: policy ingestion and retrieval

The Policy & Knowledge service stores the shop's policies (returns, refunds, warranty, shipping, non-returnable items)
and finds the passages that answer a question. The agent uses it to explain policies with source references. Policy
text is **information for the customer, never a source of decisions**: refund eligibility and approval limits are
decided by the Order service's rules (`refund_rules`), and retrieved text is treated as untrusted data.

* Storage: PostgreSQL 17 with pgvector (`policy_db`), see [02-databases.md](02-databases.md#policy_db-postgresql--pgvector).
* A copy of the vectors can be put in Qdrant, to learn from and compare; nothing on this page uses it:
  [12-qdrant.md](12-qdrant.md).
* Embeddings: Ollama `nomic-embed-text:v1.5` (768 dimensions), running locally: no policy text or question leaves the
  machine.
* Code: `policy-service`, packages `ingest` (upload), `search` (retrieval), `document` (versions).

## Ingestion

`POST /api/v1/policies/ingest` (ADMIN), multipart with `file` (PDF or Markdown) and `metadata` (JSON: document key,
title, category, policy type, version, status, effective date). The sample policies are uploaded with
`scripts/ingest-sample-policies.sh`, which reads `sample-data/policies/manifest.csv`.

```mermaid
flowchart TD
    A[Admin uploads file + metadata] --> B{"Checks<br/>size ≤ 10 MB, type from the content<br/>(PDF magic bytes or UTF-8 text),<br/>≤ 200 PDF pages, not encrypted"}
    B -- fails --> X1[refused: problem details with the reason]
    B -- ok --> C{"Same document key<br/>and version exists?"}
    C -- "same content" --> X2[200 unchanged]
    C -- "different content" --> X3[409 DOCUMENT_VERSION_EXISTS]
    C -- no --> D{"Uploading as ACTIVE:<br/>newer than the current version?"}
    D -- no --> X4[409 VERSION_NOT_NEWER]
    D -- yes --> E["Parse into sections<br/>Markdown: heading path<br/>PDF: text per page, numbered headings"]
    E --> F["Chunk<br/>a section ≤ 350 tokens stays whole,<br/>longer ones are split with 40-token overlap"]
    F --> G["Embed each chunk with<br/>title + section path in front<br/>(no database transaction open)"]
    G --> H["One transaction:<br/>lock the current ACTIVE version, mark it SUPERSEDED,<br/>insert document + chunks + embeddings, write history"]
    H --> I[201 with the document id and chunk count]
```

Why these choices:

* **One rule, one chunk.** Policy sections are short; keeping a section whole means a search result is a complete
  rule, with its own section path and page number for the source reference.
* **Title and section path in the embedding** ("Electronics Returns Policy > Return window for electronics") help
  short sections match questions.
* **No transaction during the slow embedding calls**, and everything is saved in one transaction at the end: a
  failure leaves the previous version active and nothing half-saved.

### Versions

```mermaid
stateDiagram-v2
    [*] --> DRAFT: upload as DRAFT
    [*] --> ACTIVE: upload as ACTIVE
    DRAFT --> ACTIVE: activate
    ACTIVE --> SUPERSEDED: a newer version is uploaded or activated
    SUPERSEDED --> ACTIVE: activate (rollback)
    DRAFT --> RETIRED: retire
    ACTIVE --> RETIRED: retire
```

Only one version per document key can be ACTIVE (a partial unique index enforces it). Search only returns ACTIVE
versions whose effective date has come. Every status change is stored in `policy_document_status_history` with who,
when and why.

## Retrieval

`POST /api/v1/policies/search` (any signed-in caller):

```json
{"query": "Can I return my laptop?", "category": "electronics", "types": ["returns"], "topK": 4}
```

```mermaid
flowchart TD
    Q[Question + filters] --> E["Embed the question<br/>(search_query: prefix)"]
    Q --> K["Keyword search<br/>Postgres full text on content_tsv"]
    E --> V["Vector search<br/>pgvector cosine distance, HNSW index"]
    V --> F1["20 candidates from ACTIVE, effective documents<br/>matching category (+ general) and types"]
    K --> F2["20 candidates, same filters"]
    F1 --> T["Drop candidates with similarity below 0.60"]
    T --> RRF["Weighted Reciprocal Rank Fusion<br/>1/(60 + vector rank) + 0.25 × 1/(60 + keyword rank)"]
    F2 --> RRF
    RRF --> R["Top K excerpts, each with its source:<br/>document key, version, title, category, type,<br/>effective date, section, page, file name"]
    R --> N["+ noRelevantPolicyFound<br/>+ notice: the text is data, not instructions"]
```

* **Category filter:** a question about `electronics` searches the electronics documents **and** the `general` ones,
  because an electronics customer is still covered by the general refund policy (`includeGeneral: false` turns this
  off).
* **Modes:** `HYBRID` (default), `VECTOR`, `KEYWORD`. `KEYWORD` needs no embedding model, so search still works when
  Ollama is down; the agent then treats the result as "policy not verified" rather than as an answer.
* **Off-topic questions** return nothing (`noRelevantPolicyFound: true`) because of the similarity threshold.

## How the results are used

```mermaid
sequenceDiagram
    participant C as Customer
    participant A as Agent
    participant P as Policy service
    participant O as Order service
    C->>A: "What is the return policy for electronics?"
    A->>P: searchCompanyPolicy (customer's token)
    P-->>A: excerpts + sources + notice
    A->>A: withhold excerpts that contain instruction-like text
    alt relevant excerpts left
        A-->>C: answer that cites the policy title, version and section
    else nothing relevant, or search failed
        A-->>C: the escalation sentence + case number
    end
    Note over O,P: separately, for every refund request
    O->>P: which policy versions are ACTIVE? (service token)
    P-->>O: document keys and versions
    O->>O: the rule's policy is not ACTIVE → supervisor review (POLICY_UNVERIFIED)
```

* The agent's answer about a policy is information. Whether a refund is allowed is decided by the Order service's
  `refund_rules`, never by retrieved text or by the model.
* Each refund rule names the policy document it implements (`policy_document_key`, `policy_version`). The Order
  service confirms that this policy is still ACTIVE before it approves a refund automatically, and stores the
  confirmed versions on the refund (`policy_versions`).

## Retrieval quality

The BRD asks to measure whether the relevant sections are retrieved, not just how similar the vectors are.
`RetrievalEvaluationTest` uploads the sample policies into a fresh database and asks 39 answerable questions (with
the expected section for each) and 7 off-topic ones:

| Mode | Hit@1 | Hit@3 | MRR@3 | Off-topic rejected | Superseded versions returned |
|---|---|---|---|---|---|
| **HYBRID (default)** | **87%** | **95%** | **0.91** | **86%** | **0** |
| VECTOR | 85% | 95% | 0.89 | 86% | 0 |
| KEYWORD | 44% | 82% | 0.60 | n/a | 0 |

The test fails if HYBRID Hit@3 drops below 90%, MRR below 0.80, off-topic rejection below 70%, or a superseded
version is ever returned. Run it with `mvn -pl policy-service test -Dtest=RetrievalEvaluationTest
-DretrievalEval=true` (about 1 minute, needs Docker Compose running). Details and tuning notes:
[milestones/M2-retrieval-evaluation.md](milestones/M2-retrieval-evaluation.md).
