# 12. Qdrant: a second vector database to learn from

Qdrant is a database made for one job: storing vectors and finding the ones closest to another vector. This project
already does that with PostgreSQL + pgvector ([06-rag-flow.md](06-rag-flow.md)). Qdrant runs **next to it** with a copy
of the same policy vectors, so you can learn it with real data and compare the two.

The assistant and the Help page still use pgvector. If Qdrant is stopped, only the three endpoints on this page fail.

```mermaid
flowchart LR
    up[Admin uploads a policy] --> ps[policy-service]
    ps -- "text to vector" --> ol[Ollama<br/>nomic-embed-text]
    ps -- "policies, chunks, vectors" --> pg[("PostgreSQL + pgvector<br/>the master copy")]
    pg -- "automatic sync: active policies only" --> qd[("Qdrant<br/>collection policy_chunks")]
    q[Question] -- "text to vector (Ollama)" --> s[Search] --> qd
```

## The words Qdrant uses

| Qdrant | In PostgreSQL terms | Here |
|---|---|---|
| Collection | a table | `policy_chunks`: vectors of 768 numbers, compared by cosine |
| Point | a row | one policy chunk |
| Point id | the primary key (a whole number or a UUID) | the chunk's id in PostgreSQL |
| Vector | the `embedding` column | made by `nomic-embed-text` when the policy was uploaded |
| Payload | the other columns, as JSON | text, title, section, category, type, document key, version |
| Payload index | an index on a column | on `category`, because searches filter on it |
| Score | `1 - (embedding <=> question)` | 1 = same meaning, 0 = unrelated |

## Start it

1. Put a long random key in your `.env`: `QDRANT_API_KEY=` followed by the output of `openssl rand -hex 32`
   (Git Bash has `openssl`). The same key opens the dashboard. To change it later: edit `.env`, run
   `docker compose up -d qdrant` (the data stays) and restart the policy service.
2. `docker compose up -d qdrant`
3. Restart the policy service: `mvn -pl policy-service spring-boot:run`

| Address | For |
|---|---|
| http://localhost:6333/dashboard | the web dashboard; paste the `QDRANT_API_KEY` once |
| `localhost:6333` | REST API |
| `localhost:6334` | gRPC, used by the Java client (this computer only) |

Port 6333 is also open to the local network: from another computer use this computer's address, for example
http://192.168.1.97:6333/dashboard. There is no HTTPS, so the key travels as plain text: use a development key only.
To allow this computer only again, write `"127.0.0.1:6333:6333"` in `docker-compose.yml` and run
`docker compose up -d qdrant`.

## Try it: connect, store, search

In the browser, at http://localhost:8080/swagger-ui.html:

1. Under "Select a definition" choose **User Management** and run `POST /api/v1/auth/login` as `admin@example.com`
   ([sample accounts](../README.md#sample-accounts-development-only)).
2. Press **Authorize** and paste the `accessToken`.
3. Switch to **Policy & Knowledge** and run the three `qdrant-controller` calls in order.

Or in Git Bash:

```bash
ADMIN=$(curl -s -X POST localhost:8080/api/v1/auth/login -H 'Content-Type: application/json' \
  -d '{"email":"admin@example.com","password":"Password123!"}' | sed -E 's/.*"accessToken":"([^"]+)".*/\1/')

# 1. Connect: server version, and how many points are stored
curl -s localhost:8080/api/v1/policies/qdrant -H "Authorization: Bearer $ADMIN"

# 2. Store: copy what changed in the active policies from PostgreSQL. Happens by itself (next section); calling it
#    shows the difference it found, for example {"added":0,"removed":0,"totalPoints":32}
curl -s -X POST localhost:8080/api/v1/policies/qdrant/sync -H "Authorization: Bearer $ADMIN"

# 3. Search by meaning
curl -s -X POST localhost:8080/api/v1/policies/qdrant/search -H "Authorization: Bearer $ADMIN" \
  -H 'Content-Type: application/json' -d '{"query":"Can I send back a laptop I have opened?","category":"electronics"}'

# The same question to pgvector: the same passages, the same scores
curl -s -X POST localhost:8080/api/v1/policies/search -H "Authorization: Bearer $ADMIN" \
  -H 'Content-Type: application/json' \
  -d '{"query":"Can I send back a laptop I have opened?","category":"electronics","mode":"VECTOR"}'
```

Things to try in the search:

* `"minScore": 0` shows the results that are normally dropped. The default is 0.60, as in the normal policy search.
* Ask something unrelated ("What is the capital of France?"). Nothing scores 0.60, so the answer is empty.
* Leave out `category` to search every policy. With it, the `general` policies are searched too.

## Automatic sync

Nobody has to call `sync`: Qdrant follows the policies by itself.

| When | What starts it | Delay |
|---|---|---|
| A policy is uploaded, activated or retired | the event `PolicyChanged`, heard once the change is saved | a few seconds |
| Regularly (`policy.qdrant.sync-interval`, 5 minutes) | a scheduled check | at most one interval |

The regular check repairs what the first one missed: a change made while Qdrant was down, or a collection deleted in
the dashboard (try it: it comes back at the next check). Both run in the background, so an upload never waits for
Qdrant and never fails because of it. The log says what each sync changed; a Qdrant outage is logged once, and once
more when Qdrant is back. For example:

```text
WARN  QdrantAutoSync : Could not update Qdrant after the regular check: qdrant: Qdrant does not answer. ...
INFO  QdrantAutoSync : Qdrant updated after the regular check: 0 points added, 0 removed, 32 in total
INFO  QdrantAutoSync : Qdrant updated after policy electronics-returns version 2.0 became ACTIVE: 4 points added, 3 removed, 33 in total
```

Each sync sends **only the difference**: it compares the chunk ids policy search can return (PostgreSQL) with the point
ids in Qdrant (read with *scroll*, ids only), copies the missing chunks and deletes the points that are no longer
searchable. A point already in Qdrant is never sent again: a chunk does not change after upload, because a change is a
new version with new chunks. Only one sync runs at a time, so the last one always leaves the latest state.

`QDRANT_AUTO_SYNC=false` (or `policy.qdrant.auto-sync: false`) switches it off; then only the `sync` call updates Qdrant.
The tests switch it off where it is not what they test: a test database must never "repair" your local Qdrant.

### Qdrant directly, without our code

The dashboard's **Console** tab sends REST calls. This one finds the electronics chunks most similar to chunk 19 (take
any id from a search result):

```json
POST collections/policy_chunks/points/query
{
  "query": 19,
  "limit": 3,
  "with_payload": ["title", "section"],
  "filter": { "must": [{ "key": "category", "match": { "value": "electronics" } }] }
}
```

In **Collections → policy_chunks** you can look at every point, and "Find Similar" does the same search with a click.

## How the code does it

Everything is in `policy-service`, package `com.ecom.policy.qdrant`:

| Step | Where | What to look at |
|---|---|---|
| Settings | `application.yml` (`policy.qdrant`), `QdrantProperties` | host, port, key, collection name, timeout, automatic sync |
| 1. Connect | `QdrantConfig` | one `QdrantClient` for the whole service |
| 2. Store | `QdrantPolicyStore.createCollectionIfMissing`, `pointIds`, `upsert`, `delete` | the collection, the ids already there, then the points |
| 3. Search | `QdrantPolicyStore.search` | nearest vector + filter + lowest score + limit, in one query |
| Putting it together | `QdrantPolicyService` | `sync` works out the difference; `search` calls Ollama for the question, then the store |
| Automatic sync | `PolicyChanged` (published by `IngestionService`, `PolicyDocumentService`), `QdrantAutoSync` | `@TransactionalEventListener`, `@Async`, `@Scheduled` |
| Tests | `QdrantIntegrationTest`, `QdrantAutoSyncIntegrationTest` | a real Qdrant in a container: results compared with pgvector; upload, replace, retire, Qdrant paused, collection deleted |

Three rules that matter in any project with a vector database:

1. **Embed questions and stored text with the same model.** Vectors of two models cannot be compared. After a change of
   model, delete the collection (dashboard or REST) and sync again; a collection's vector length cannot be changed.
2. **Use your own ids.** The point id is the chunk id, so a second sync overwrites points instead of adding copies.
3. **Keep the master copy somewhere else.** Vectors can always be made again from the text in PostgreSQL.

## Qdrant or pgvector?

| | pgvector (used by the application) | Qdrant |
|---|---|---|
| Where the data is | with the policies, in one transaction | a copy that must be kept up to date |
| Filters | any SQL, including joins | fields in the payload |
| Keyword + meaning search | PostgreSQL full text, merged by our code | possible with sparse vectors (not built here) |
| Good for | data that is already in PostgreSQL, up to a few million vectors | very many vectors, or many searches at once, on a server of its own |
| To run | nothing extra | one more server to secure, back up and watch |

For the shop's 32 active chunks both answer at once, so **pgvector stays the right choice for the application today**.
With so few vectors neither needs its index: Qdrant compares the question with every point (the collection's
`indexed_vectors_count` is 0) and only builds an HNSW index when a segment holds more than about 10 MB of vectors.

## Limits of this example

* **The copy can be behind for a moment:** a few seconds after a change, and up to one `sync-interval` after Qdrant was
  down. A customer must never see a replaced or withdrawn policy, so these endpoints stay for administrators only.
* **One policy service.** The policy-change event reaches only the service that made the change. With several
  instances each one still syncs from the same PostgreSQL, and the regular check repairs a rare overlap of two of them.
* To use Qdrant for the assistant, change `PolicySearchService`, so the endpoint and its callers stay the same, and
  decide whether a few seconds' delay after a policy change is acceptable there.
* The connection has no TLS: gRPC (6334) is open on this machine only, and the REST port 6333 on the local network
  with a key that travels as plain text. For another server set `QDRANT_HOST`, `QDRANT_GRPC_PORT` and
  `QDRANT_USE_TLS=true`.

## When something goes wrong

| Answer | Reason |
|---|---|
| 404 on `/api/v1/policies/qdrant` | the policy service still runs the old code: restart it |
| 403 | not signed in as an administrator |
| 409 `QDRANT_COLLECTION_MISSING` | nothing stored yet: call `sync` first |
| 503 "Qdrant does not answer" | the container is not running: `docker compose up -d qdrant` |
| 503 "Qdrant refused the API key" | the container and the service have different keys. Set `QDRANT_API_KEY` in `.env`, run `docker compose up -d qdrant` and restart the service |
| 503 "embedding-model" | Ollama is not running: it turns the question into a vector |
| `totalPoints` is 0 | no policies yet: `bash scripts/ingest-sample-policies.sh` |
| A changed policy is not in Qdrant | look for `QdrantAutoSync` in the policy service's log; the regular check repairs it within `sync-interval` |
