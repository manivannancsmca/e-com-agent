package com.ecom.agent.audit;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.ecom.agent.execution.ToolCallRecord;
import com.ecom.common.web.CorrelationId;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Stores one row per chat message the agent handled ({@code agent_executions}) and one per tool the model called
 * ({@code agent_tool_calls}), BRD NFR-3 and NFR-6. Message and answer texts are not stored: only ids, statuses,
 * the validated tool arguments, token counts and timings.
 *
 * <p>A failure here is only logged: the customer still gets the answer.
 */
@Component
public class ExecutionLog {

    private static final Logger log = LoggerFactory.getLogger(ExecutionLog.class);
    private static final String INSERT_EXECUTION = "INSERT INTO agent_executions (execution_id, customer_id, "
            + "session_id, correlation_id, status, model, prompt_version, input_tokens, output_tokens, latency_ms, "
            + "escalation_id, guard_findings, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
    private static final String INSERT_TOOL_CALL = "INSERT INTO agent_tool_calls (execution_id, position, tool, "
            + "arguments, outcome, duration_ms) VALUES (?, ?, ?, ?, ?, ?)";
    private static final String SELECT_TOOL_CALLS = "SELECT tool, arguments, outcome, duration_ms "
            + "FROM agent_tool_calls WHERE execution_id = ? ORDER BY position";

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final JsonMapper json;
    private final Clock clock;

    public ExecutionLog(JdbcTemplate jdbc, PlatformTransactionManager transactionManager, JsonMapper json,
            Clock clock) {
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactionManager);
        this.json = json;
        this.clock = clock;
    }

    /**
     * What one agent execution did, as reported in the chat response.
     *
     * @param guardFindings what the prompt-injection guards noticed, e.g. "POLICY_EXCERPT:ignore-instructions"
     */
    public record Entry(String executionId, long customerId, String sessionId, String status, String model,
            String promptVersion, Integer inputTokens, Integer outputTokens, long latencyMs, String escalationId,
            List<ToolCallRecord> toolCalls, List<String> guardFindings) {
    }

    public void save(Entry entry) {
        try {
            transaction.executeWithoutResult(status -> {
                jdbc.update(INSERT_EXECUTION, entry.executionId(), entry.customerId(), entry.sessionId(),
                        CorrelationId.current(), entry.status(), entry.model(), entry.promptVersion(),
                        entry.inputTokens(), entry.outputTokens(), entry.latencyMs(), entry.escalationId(),
                        guardFindings(entry), Timestamp.from(clock.instant()));
                int position = 0;
                for (ToolCallRecord call : entry.toolCalls()) {
                    position++;
                    jdbc.update(INSERT_TOOL_CALL, entry.executionId(), position, call.tool(),
                            json.writeValueAsString(call.arguments()), call.outcome(), call.durationMs());
                }
            });
        } catch (RuntimeException e) {
            log.warn("Agent execution {} could not be stored: {}", entry.executionId(), e.getClass().getSimpleName());
        }
    }

    /**
     * The tools the model called in one execution, in order: shown to the supervisor who answers an escalation.
     * Empty when the execution was not stored.
     */
    public List<ToolCallRecord> toolCalls(String executionId) {
        return jdbc.query(SELECT_TOOL_CALLS, (row, rowNumber) -> new ToolCallRecord(row.getString("tool"),
                json.readValue(row.getString("arguments"), new TypeReference<Map<String, String>>() {
                }), row.getString("outcome"), row.getLong("duration_ms")), executionId);
    }

    private static String guardFindings(Entry entry) {
        if (entry.guardFindings().isEmpty()) {
            return null;
        }
        String joined = String.join(",", entry.guardFindings());
        return joined.length() <= 300 ? joined : joined.substring(0, 300);
    }
}
