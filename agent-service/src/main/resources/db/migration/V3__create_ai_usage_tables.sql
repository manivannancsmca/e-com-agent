-- AI chat usage budgets (after Milestone 5): per-customer limits and the usage ledger.
-- The default limits are in application.yml (agent.usage.default-budget). Rows are never deleted: days and months are
-- computed from the timestamps, so history stays complete.

-- Per-customer overrides of the default limits. A NULL limit means "use the default from the configuration", so a
-- change of the defaults applies to every customer who has no override for that limit. The row is created the first
-- time the customer chats, and it is locked (SELECT ... FOR UPDATE) while a request is checked and its allowance
-- reserved, so concurrent requests of one customer, on any number of instances, are checked one after the other.
CREATE TABLE ai_user_budgets (
    customer_id            BIGINT         NOT NULL,              -- the user id from the token
    status                 VARCHAR(10)    NOT NULL,              -- ACTIVE, or SUSPENDED: no AI chat at all
    budget_enabled         BOOLEAN        NOT NULL,              -- FALSE: no request, token or cost budget (rate limits stay)
    requests_per_minute    INT            NULL,
    requests_per_hour      INT            NULL,
    daily_request_limit    INT            NULL,
    monthly_request_limit  INT            NULL,
    daily_token_limit      BIGINT         NULL,
    monthly_token_limit    BIGINT         NULL,
    monthly_cost_limit     DECIMAL(12,2)  NULL,                  -- in agent.usage.pricing.currency
    updated_by             BIGINT         NULL,                  -- the administrator's user id; NULL: created on first use
    created_at             TIMESTAMP(6)   NOT NULL,
    updated_at             TIMESTAMP(6)   NOT NULL,
    PRIMARY KEY (customer_id)
) ENGINE = InnoDB;

-- One row per request that uses the language model: a customer's chat message (purpose CHAT, counted in the budget)
-- or a replacement-offer draft the agent writes on its own (PROPOSAL_MESSAGE, recorded only).
-- A chat row is inserted BEFORE the model is called, as a reservation (status RESERVED, reserved_tokens and
-- reserved_cost hold the estimated allowance), and settled afterwards with the real usage (status SETTLED).
-- A reservation that is never settled (the instance stopped) is EXPIRED by a job; its allowance is released.
-- No message or answer text is stored.
CREATE TABLE ai_usage_records (
    id                        BIGINT         NOT NULL AUTO_INCREMENT,
    request_id                VARCHAR(36)    NOT NULL,           -- the agent execution id (chat) or the proposal id
    purpose                   VARCHAR(20)    NOT NULL,           -- CHAT or PROPOSAL_MESSAGE
    customer_id               BIGINT         NOT NULL,
    session_id                VARCHAR(64)    NULL,               -- the conversation
    correlation_id            VARCHAR(64)    NULL,
    status                    VARCHAR(10)    NOT NULL,           -- RESERVED, SETTLED or EXPIRED
    request_status            VARCHAR(30)    NULL,               -- how the request ended: ANSWERED, ESCALATED, MODEL_UNAVAILABLE, ...
    provider                  VARCHAR(30)    NOT NULL,           -- ollama
    model                     VARCHAR(80)    NOT NULL,
    reserved_tokens           INT            NOT NULL,
    reserved_cost             DECIMAL(14,6)  NOT NULL,
    model_calls               INT            NULL,               -- one chat message can call the model several times (tools)
    input_tokens              INT            NULL,
    output_tokens             INT            NULL,
    total_tokens              INT            NULL,
    usage_type                VARCHAR(10)    NULL,               -- ACTUAL (reported by the provider), ESTIMATED (tokenizer) or NONE
    input_price_per_million   DECIMAL(14,6)  NULL,               -- the prices used, so old costs stay explainable
    output_price_per_million  DECIMAL(14,6)  NULL,
    pricing_version           VARCHAR(40)    NULL,
    cost                      DECIMAL(14,6)  NULL,               -- in currency
    currency                  CHAR(3)        NOT NULL,
    created_at                TIMESTAMP(6)   NOT NULL,           -- when the request started: decides its day and month
    settled_at                TIMESTAMP(6)   NULL,
    PRIMARY KEY (id),
    -- The same request is recorded once, even if it is settled or recorded twice.
    UNIQUE KEY uk_ai_usage_records_request (purpose, request_id),
    KEY ix_ai_usage_records_customer_time (customer_id, purpose, created_at),
    KEY ix_ai_usage_records_open (status, created_at)
) ENGINE = InnoDB;
