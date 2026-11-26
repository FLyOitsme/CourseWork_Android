CREATE TABLE masters (
  id VARCHAR(64) PRIMARY KEY,
  branch_id VARCHAR(64) NOT NULL UNIQUE,
  name VARCHAR(255) NOT NULL
);
CREATE TABLE reservations (
  id VARCHAR(64) PRIMARY KEY,
  branch_id VARCHAR(64) NOT NULL,
  master_id VARCHAR(64) NOT NULL,
  visit_at TIMESTAMP WITH TIME ZONE NOT NULL,
  CONSTRAINT fk_reservation_master FOREIGN KEY (master_id) REFERENCES masters(id),
  CONSTRAINT uq_branch_slot UNIQUE (branch_id, visit_at)
);
