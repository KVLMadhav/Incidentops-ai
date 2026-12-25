-- What one model call cost and how long it took. NULL means the provider did not report it (fake provider, or no call was made).
ALTER TABLE ai_investigations ADD COLUMN input_tokens INTEGER;
ALTER TABLE ai_investigations ADD COLUMN output_tokens INTEGER;
ALTER TABLE ai_investigations ADD COLUMN latency_ms BIGINT;
