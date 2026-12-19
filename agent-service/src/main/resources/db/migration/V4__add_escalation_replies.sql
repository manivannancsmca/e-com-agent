-- Escalations page (after M5): supervisors and administrators read an escalated chat, answer the customer and
-- close the case.

ALTER TABLE escalations
    -- Copy of the chat's latest messages (customer and assistant), saved when the case opens and refreshed when the
    -- same chat escalates again while the case is open. The chat itself leaves Redis 2 hours after its last message.
    ADD COLUMN conversation JSON NULL AFTER customer_message,
    ADD COLUMN closed_at    TIMESTAMP(6) NULL,
    ADD COLUMN closed_by    BIGINT NULL,                       -- user id of the supervisor or administrator
    ADD KEY ix_escalations_status (status, created_at);

-- Each reply is sent to the customer as a notification (agent.escalation.replied). Rows are only ever inserted.
CREATE TABLE escalation_replies (
    id             BIGINT         NOT NULL AUTO_INCREMENT,
    escalation_id  VARCHAR(20)    NOT NULL,
    message        VARCHAR(2000)  NOT NULL,
    replied_by     BIGINT         NOT NULL,                    -- user id of the supervisor or administrator
    created_at     TIMESTAMP(6)   NOT NULL,
    PRIMARY KEY (id),
    KEY ix_escalation_replies_case (escalation_id, created_at),
    CONSTRAINT fk_escalation_replies_case FOREIGN KEY (escalation_id) REFERENCES escalations (escalation_id)
) ENGINE = InnoDB;
