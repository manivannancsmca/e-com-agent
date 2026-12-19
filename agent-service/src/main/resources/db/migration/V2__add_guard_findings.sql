-- Milestone 5: what the prompt-injection guards noticed during an agent execution (BRD NFR-5, NFR-6), for example
-- "CUSTOMER_MESSAGE:ignore-instructions,REPLY:completion-claim-before-confirmation". NULL when nothing was noticed.
-- Rule names only: the message and answer texts are still not stored.
ALTER TABLE agent_executions ADD COLUMN guard_findings VARCHAR(300) NULL AFTER escalation_id;
