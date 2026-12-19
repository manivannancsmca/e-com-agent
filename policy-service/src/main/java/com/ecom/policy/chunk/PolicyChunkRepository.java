package com.ecom.policy.chunk;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.stereotype.Repository;

import com.ecom.policy.document.PolicyStatus;
import com.ecom.policy.document.PolicyType;

/**
 * Reads and writes {@code policy_chunks} with plain SQL. JPA is not used here because the interesting
 * parts are PostgreSQL features: the pgvector distance operator {@code <=>} and full-text search
 * ({@code tsvector @@ tsquery}).
 *
 * <p>Every search query joins {@code policy_documents} and keeps only ACTIVE, already-effective versions
 * embedded with the current model, so an old or withdrawn policy can never be returned.
 */
@Repository
public class PolicyChunkRepository {

    /** Cosine similarity between a chunk and the question: 1 = same meaning, 0 = unrelated. */
    private static final String SIMILARITY = "1 - (c.embedding <=> CAST(:vector AS vector))";

    private final NamedParameterJdbcTemplate jdbc;

    public PolicyChunkRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** A chunk as stored, for the admin view of a document. */
    public record StoredChunk(long id, int chunkIndex, String sectionPath, Integer pageNumber, int tokenCount,
            String content) {
    }

    /** One retriever's opinion of a chunk: its id and score (similarity, or keyword rank). */
    public record Candidate(long chunkId, double score) {
    }

    /** Everything a search result shows about a chunk and the document it comes from. */
    public record ChunkHit(long chunkId, int chunkIndex, String sectionPath, Integer pageNumber, String content,
            long documentId, String documentKey, String title, String version, String category, PolicyType type,
            PolicyStatus status, LocalDate effectiveFrom, String sourceFilename, Double similarity) {
    }

    /**
     * Which documents a search may look at.
     *
     * @param categories empty = every category
     * @param types      empty = every policy type
     */
    public record SearchFilter(LocalDate today, String embeddingModel, List<String> categories,
            List<PolicyType> types) {
    }

    /** A chunk with its vector and the document details worth storing next to it, for the copy in Qdrant. */
    public record EmbeddedChunk(long chunkId, String sectionPath, String content, String documentKey, String title,
            String version, String category, PolicyType type, List<Float> vector) {
    }

    public void insertAll(long documentId, List<ChunkDraft> chunks, List<String> vectorLiterals) {
        String sql = """
                INSERT INTO policy_chunks
                    (document_id, chunk_index, section_path, page_number, content, token_count, embedding)
                VALUES
                    (:documentId, :chunkIndex, :sectionPath, :pageNumber, :content, :tokenCount,
                     CAST(:embedding AS vector))
                """;
        SqlParameterSource[] rows = new SqlParameterSource[chunks.size()];
        for (int i = 0; i < chunks.size(); i++) {
            ChunkDraft chunk = chunks.get(i);
            rows[i] = new MapSqlParameterSource()
                    .addValue("documentId", documentId)
                    .addValue("chunkIndex", chunk.chunkIndex())
                    .addValue("sectionPath", chunk.sectionPath())
                    .addValue("pageNumber", chunk.pageNumber(), Types.INTEGER)
                    .addValue("content", chunk.content())
                    .addValue("tokenCount", chunk.tokenCount())
                    .addValue("embedding", vectorLiterals.get(i));
        }
        jdbc.batchUpdate(sql, rows);
    }

    public List<StoredChunk> findByDocument(long documentId) {
        return jdbc.query("""
                SELECT id, chunk_index, section_path, page_number, token_count, content
                FROM policy_chunks
                WHERE document_id = :documentId
                ORDER BY chunk_index
                """, new MapSqlParameterSource("documentId", documentId),
                (rs, rowNum) -> new StoredChunk(rs.getLong("id"), rs.getInt("chunk_index"),
                        rs.getString("section_path"), rs.getObject("page_number", Integer.class),
                        rs.getInt("token_count"), rs.getString("content")));
    }

    /** The ids of every chunk a search with this filter could return. */
    public List<Long> findSearchableIds(SearchFilter filter) {
        MapSqlParameterSource params = new MapSqlParameterSource();
        String sql = """
                SELECT c.id
                FROM policy_chunks c
                JOIN policy_documents d ON d.id = c.document_id
                WHERE %s
                ORDER BY c.id
                """.formatted(searchableDocuments(filter, params));
        return jdbc.queryForList(sql, params, Long.class);
    }

    /** These chunks with their stored vectors and document details, for the copy in Qdrant. */
    public List<EmbeddedChunk> findWithVectors(Collection<Long> chunkIds) {
        if (chunkIds.isEmpty()) {
            return List.of();
        }
        String sql = """
                SELECT c.id, c.section_path, c.content, d.document_key, d.title, d.version, d.category,
                       d.policy_type, CAST(c.embedding AS real[]) AS embedding
                FROM policy_chunks c
                JOIN policy_documents d ON d.id = c.document_id
                WHERE c.id IN (:ids)
                ORDER BY c.id
                """;
        return jdbc.query(sql, new MapSqlParameterSource("ids", chunkIds), (rs, rowNum) -> new EmbeddedChunk(
                rs.getLong("id"), rs.getString("section_path"), rs.getString("content"), rs.getString("document_key"),
                rs.getString("title"), rs.getString("version"), rs.getString("category"),
                PolicyType.valueOf(rs.getString("policy_type")),
                List.of((Float[]) rs.getArray("embedding").getArray())));
    }

    /**
     * By default an HNSW index scan looks at a fixed number of nearest vectors and THEN applies the WHERE
     * filters, so a filtered search could return fewer results than exist. Iterative scans (pgvector 0.8+)
     * keep scanning until the LIMIT is met. Only lasts until the current transaction ends.
     */
    public void useFilteredVectorScan() {
        jdbc.getJdbcTemplate().execute("SET LOCAL hnsw.iterative_scan = strict_order");
    }

    /** Chunks closest in meaning to the question vector, best first. Score = cosine similarity. */
    public List<Candidate> nearestByMeaning(String vectorLiteral, SearchFilter filter, int limit) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("vector", vectorLiteral)
                .addValue("limit", limit);
        String sql = """
                SELECT c.id, %s AS score
                FROM policy_chunks c
                JOIN policy_documents d ON d.id = c.document_id
                WHERE %s
                ORDER BY c.embedding <=> CAST(:vector AS vector)
                LIMIT :limit
                """.formatted(SIMILARITY, searchableDocuments(filter, params));
        return jdbc.query(sql, params, (rs, rowNum) -> new Candidate(rs.getLong("id"), rs.getDouble("score")));
    }

    /**
     * Chunks containing the question's words (after English stemming: "returns" matches "returned"),
     * best first. Score = PostgreSQL's {@code ts_rank_cd}, higher is better.
     *
     * @param tsQuery a query built by {@link com.ecom.policy.search.KeywordQuery}, never raw user text
     */
    public List<Candidate> bestKeywordMatches(String tsQuery, SearchFilter filter, int limit) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("tsQuery", tsQuery)
                .addValue("limit", limit);
        String sql = """
                SELECT c.id, ts_rank_cd(c.content_tsv, query) AS score
                FROM policy_chunks c
                JOIN policy_documents d ON d.id = c.document_id
                CROSS JOIN to_tsquery('english', :tsQuery) AS query
                WHERE c.content_tsv @@ query
                  AND %s
                ORDER BY score DESC, c.id
                LIMIT :limit
                """.formatted(searchableDocuments(filter, params));
        return jdbc.query(sql, params, (rs, rowNum) -> new Candidate(rs.getLong("id"), rs.getDouble("score")));
    }

    /**
     * Loads the chunks with their document details. When a question vector is given, the similarity is
     * computed for every chunk, including those found only by keywords.
     */
    public List<ChunkHit> load(Collection<Long> chunkIds, String vectorLiteralOrNull) {
        if (chunkIds.isEmpty()) {
            return List.of();
        }
        MapSqlParameterSource params = new MapSqlParameterSource("ids", chunkIds);
        String similarity = "CAST(NULL AS double precision)";
        if (vectorLiteralOrNull != null) {
            params.addValue("vector", vectorLiteralOrNull);
            similarity = SIMILARITY;
        }
        String sql = """
                SELECT c.id, c.chunk_index, c.section_path, c.page_number, c.content,
                       d.id AS document_id, d.document_key, d.title, d.version, d.category, d.policy_type,
                       d.status, d.effective_from, d.source_filename,
                       %s AS similarity
                FROM policy_chunks c
                JOIN policy_documents d ON d.id = c.document_id
                WHERE c.id IN (:ids)
                """.formatted(similarity);
        return jdbc.query(sql, params, PolicyChunkRepository::toHit);
    }

    private static String searchableDocuments(SearchFilter filter, MapSqlParameterSource params) {
        StringBuilder where = new StringBuilder("""
                d.status = 'ACTIVE'
                  AND d.effective_from <= :today
                  AND d.embedding_model = :embeddingModel""");
        params.addValue("today", filter.today()).addValue("embeddingModel", filter.embeddingModel());
        if (!filter.categories().isEmpty()) {
            where.append("\n  AND d.category IN (:categories)");
            params.addValue("categories", filter.categories());
        }
        if (!filter.types().isEmpty()) {
            where.append("\n  AND d.policy_type IN (:types)");
            params.addValue("types", filter.types().stream().map(Enum::name).toList());
        }
        return where.toString();
    }

    private static ChunkHit toHit(ResultSet rs, int rowNum) throws SQLException {
        return new ChunkHit(rs.getLong("id"), rs.getInt("chunk_index"), rs.getString("section_path"),
                rs.getObject("page_number", Integer.class), rs.getString("content"), rs.getLong("document_id"),
                rs.getString("document_key"), rs.getString("title"), rs.getString("version"),
                rs.getString("category"), PolicyType.valueOf(rs.getString("policy_type")),
                PolicyStatus.valueOf(rs.getString("status")), rs.getObject("effective_from", LocalDate.class),
                rs.getString("source_filename"), rs.getObject("similarity", Double.class));
    }
}
