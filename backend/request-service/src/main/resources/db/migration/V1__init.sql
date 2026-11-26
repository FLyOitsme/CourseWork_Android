CREATE TABLE repair_requests (
  id VARCHAR(64) PRIMARY KEY,
  customer_id VARCHAR(64),
  device_id VARCHAR(64),
  device_model VARCHAR(255),
  service_id VARCHAR(64),
  service_name VARCHAR(255),
  branch_id VARCHAR(64),
  branch_name VARCHAR(255),
  visit_at TIMESTAMP WITH TIME ZONE,
  note VARCHAR(1000),
  status VARCHAR(32),
  created_at TIMESTAMP WITH TIME ZONE,
  closed_at TIMESTAMP WITH TIME ZONE,
  version BIGINT NOT NULL
);
CREATE INDEX ix_requests_customer_created ON repair_requests(customer_id, created_at);
