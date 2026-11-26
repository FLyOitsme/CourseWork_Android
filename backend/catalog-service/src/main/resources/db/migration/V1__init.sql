CREATE TABLE repair_services (
  id VARCHAR(64) PRIMARY KEY,
  name VARCHAR(255),
  price_from INTEGER NOT NULL,
  description VARCHAR(255)
);
CREATE TABLE branches (
  id VARCHAR(64) PRIMARY KEY,
  name VARCHAR(255)
);
