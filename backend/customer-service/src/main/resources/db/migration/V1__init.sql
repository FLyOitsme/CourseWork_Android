CREATE TABLE customers (
  id VARCHAR(64) PRIMARY KEY,
  name VARCHAR(255),
  phone VARCHAR(255),
  client_since INTEGER NOT NULL,
  balance INTEGER NOT NULL
);
CREATE TABLE devices (
  id VARCHAR(64) PRIMARY KEY,
  customer_id VARCHAR(64) NOT NULL,
  model VARCHAR(255),
  serial VARCHAR(255),
  primary_device BOOLEAN NOT NULL,
  CONSTRAINT fk_device_customer FOREIGN KEY (customer_id) REFERENCES customers(id)
);
CREATE INDEX ix_devices_customer ON devices(customer_id);
