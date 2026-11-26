CREATE TABLE invoices (
  id VARCHAR(64) PRIMARY KEY,
  request_id VARCHAR(64) NOT NULL UNIQUE,
  customer_id VARCHAR(64) NOT NULL,
  labor_cents BIGINT NOT NULL,
  parts_cents BIGINT NOT NULL,
  amount_cents BIGINT NOT NULL,
  status VARCHAR(32) NOT NULL,
  provider_reference VARCHAR(255),
  paid_at TIMESTAMP WITH TIME ZONE,
  version BIGINT NOT NULL
);
