CREATE TABLE notifications (
  id VARCHAR(64) PRIMARY KEY,
  customer_id VARCHAR(64) NOT NULL,
  request_id VARCHAR(64) NOT NULL,
  type VARCHAR(255) NOT NULL,
  message VARCHAR(255) NOT NULL,
  status VARCHAR(32) NOT NULL,
  attempts INTEGER NOT NULL,
  created_at TIMESTAMP WITH TIME ZONE NOT NULL,
  next_attempt_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX ix_notifications_customer ON notifications(customer_id, created_at);
CREATE INDEX ix_notifications_retry ON notifications(status, next_attempt_at);
