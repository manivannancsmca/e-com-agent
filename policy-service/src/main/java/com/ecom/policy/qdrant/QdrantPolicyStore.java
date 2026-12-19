package com.ecom.policy.qdrant;

import static io.qdrant.client.ConditionFactory.matchKeywords;
import static io.qdrant.client.PointIdFactory.id;
import static io.qdrant.client.QueryFactory.nearest;
import static io.qdrant.client.ValueFactory.value;
import static io.qdrant.client.VectorsFactory.vectors;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;

import org.springframework.stereotype.Component;

import com.ecom.common.exception.ConflictException;
import com.ecom.common.exception.DownstreamServiceException;
import com.ecom.policy.chunk.PolicyChunkRepository.EmbeddedChunk;
import com.ecom.policy.config.PolicyProperties;
import com.google.common.util.concurrent.ListenableFuture;

import io.grpc.Status;
import io.qdrant.client.QdrantClient;
import io.qdrant.client.WithPayloadSelectorFactory;
import io.qdrant.client.WithVectorsSelectorFactory;
import io.qdrant.client.grpc.Collections.Distance;
import io.qdrant.client.grpc.Collections.PayloadSchemaType;
import io.qdrant.client.grpc.Collections.VectorParams;
import io.qdrant.client.grpc.Common.Filter;
import io.qdrant.client.grpc.Common.PointId;
import io.qdrant.client.grpc.Points.PointStruct;
import io.qdrant.client.grpc.Points.QueryPoints;
import io.qdrant.client.grpc.Points.RetrievedPoint;
import io.qdrant.client.grpc.Points.ScoredPoint;
import io.qdrant.client.grpc.Points.ScrollPoints;
import io.qdrant.client.grpc.Points.ScrollResponse;

/**
 * Every call this service makes to Qdrant. The words Qdrant uses, next to the ones we know from PostgreSQL:
 * <ul>
 *   <li><b>collection</b>: a table. All its vectors have the same length and are compared in the same way;</li>
 *   <li><b>point</b>: a row. It has an id, a vector and a payload. Ours is one policy chunk;</li>
 *   <li><b>payload</b>: the other columns, as JSON. Returned with a result and usable as a filter;</li>
 *   <li><b>score</b>: how close a point is to the question. With cosine: 1 = same meaning, 0 = unrelated.</li>
 * </ul>
 * The client answers with futures; {@link #await} waits for them and turns failures into our own errors.
 */
@Component
public class QdrantPolicyStore {

    /** Point ids read in one scroll call. */
    private static final int IDS_PER_PAGE = 1000;

    private final QdrantClient client;
    private final String collection;
    private final int vectorSize;

    public QdrantPolicyStore(QdrantClient client, QdrantProperties settings, PolicyProperties policy) {
        this.client = client;
        this.collection = settings.collection();
        this.vectorSize = policy.embedding().dimensions();
    }

    public String collection() {
        return collection;
    }

    /** The simplest call there is: shows that the address and the port are right. */
    public String serverVersion() {
        return await(client.healthCheckAsync()).getVersion();
    }

    public boolean collectionExists() {
        return await(client.collectionExistsAsync(collection));
    }

    public long countPoints() {
        return await(client.countAsync(collection));
    }

    /** Like CREATE TABLE IF NOT EXISTS. The vector length must be the one the embedding model produces. */
    public void createCollectionIfMissing() {
        if (collectionExists()) {
            return;
        }
        await(client.createCollectionAsync(collection, VectorParams.newBuilder()
                .setSize(vectorSize)
                .setDistance(Distance.Cosine)
                .build()));
        // Searches filter on the category. Like a database index, this keeps that fast when there are many points.
        await(client.createPayloadIndexAsync(collection, "category", PayloadSchemaType.Keyword, null, true, null,
                null));
    }

    /**
     * The ids of all points, read page by page ("scroll"). Only the ids: no payload and no vectors are sent, so
     * this stays cheap with many points.
     */
    public Set<Long> pointIds() {
        Set<Long> ids = new HashSet<>();
        PointId nextPage = null;
        do {
            ScrollPoints.Builder page = ScrollPoints.newBuilder()
                    .setCollectionName(collection)
                    .setLimit(IDS_PER_PAGE)
                    .setWithPayload(WithPayloadSelectorFactory.enable(false))
                    .setWithVectors(WithVectorsSelectorFactory.enable(false));
            if (nextPage != null) {
                page.setOffset(nextPage);
            }
            ScrollResponse answer = await(client.scrollAsync(page.build()));
            for (RetrievedPoint point : answer.getResultList()) {
                ids.add(point.getId().getNum());
            }
            nextPage = answer.hasNextPageOffset() ? answer.getNextPageOffset() : null;
        } while (nextPage != null);
        return ids;
    }

    /** Step 2, store: "upsert" inserts new points and overwrites points whose id is already there. */
    public void upsert(List<EmbeddedChunk> chunks) {
        await(client.upsertAsync(collection, chunks.stream().map(QdrantPolicyStore::toPoint).toList()));
    }

    private static PointStruct toPoint(EmbeddedChunk chunk) {
        return PointStruct.newBuilder()
                .setId(id(chunk.chunkId()))
                .setVectors(vectors(chunk.vector()))
                .putAllPayload(Map.of(
                        "content", value(chunk.content()),
                        "title", value(chunk.title()),
                        "section", value(chunk.sectionPath()),
                        "category", value(chunk.category()),
                        "type", value(chunk.type().code()),
                        "documentKey", value(chunk.documentKey()),
                        "version", value(chunk.version())))
                .build();
    }

    /** Removes these points, such as the text of a replaced policy version. */
    public void delete(List<Long> chunkIds) {
        await(client.deleteAsync(collection, chunkIds.stream().map(chunkId -> id(chunkId)).toList()));
    }

    /**
     * Step 3, search: the points whose vectors are closest to the question's vector, best first.
     *
     * @param categories only points with one of these categories; empty = every category
     * @param minScore   points with a lower score are left out
     */
    public List<QdrantHit> search(float[] questionVector, List<String> categories, double minScore, int limit) {
        QueryPoints.Builder query = QueryPoints.newBuilder()
                .setCollectionName(collection)
                .setQuery(nearest(questionVector))
                .setScoreThreshold((float) minScore)
                .setLimit(limit)
                .setWithPayload(WithPayloadSelectorFactory.enable(true));
        if (!categories.isEmpty()) {
            query.setFilter(Filter.newBuilder().addMust(matchKeywords("category", categories)));
        }
        return await(client.queryAsync(query.build())).stream().map(QdrantPolicyStore::toHit).toList();
    }

    /** One search result: the score Qdrant computed, and the payload stored with the point. */
    public record QdrantHit(long chunkId, float score, String content, String title, String section, String category,
            String type, String documentKey, String version) {
    }

    private static QdrantHit toHit(ScoredPoint point) {
        return new QdrantHit(point.getId().getNum(), point.getScore(), text(point, "content"), text(point, "title"),
                text(point, "section"), text(point, "category"), text(point, "type"), text(point, "documentKey"),
                text(point, "version"));
    }

    private static String text(ScoredPoint point, String field) {
        return point.getPayloadOrThrow(field).getStringValue();
    }

    private <T> T await(ListenableFuture<T> answer) {
        try {
            return answer.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new DownstreamServiceException("qdrant", "The call was interrupted.", e);
        } catch (ExecutionException e) {
            Status.Code code = Status.fromThrowable(e.getCause()).getCode();
            if (code == Status.Code.NOT_FOUND) {
                throw new ConflictException("QDRANT_COLLECTION_MISSING", "The Qdrant collection '" + collection
                        + "' does not exist yet. Fill it with POST /api/v1/policies/qdrant/sync.");
            }
            throw new DownstreamServiceException("qdrant", switch (code) {
                case UNAVAILABLE, DEADLINE_EXCEEDED ->
                        "Qdrant does not answer. Is the container running (docker compose up -d qdrant)?";
                case UNAUTHENTICATED, PERMISSION_DENIED ->
                        "Qdrant refused the API key. The container and this service must use the same QDRANT_API_KEY.";
                default -> "Qdrant refused the call (" + code + ").";
            }, e.getCause());
        }
    }
}
