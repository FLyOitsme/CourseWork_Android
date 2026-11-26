CREATE TABLE request_outbox (
  id VARCHAR(64) PRIMARY KEY,
  request_id VARCHAR(64) NOT NULL,
  customer_id VARCHAR(64) NOT NULL,
  kind VARCHAR(32) NOT NULL,
  type VARCHAR(255),
  message VARCHAR(255),
  attempts INTEGER NOT NULL,
  next_attempt_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX ix_request_outbox_retry ON request_outbox(next_attempt_at);
