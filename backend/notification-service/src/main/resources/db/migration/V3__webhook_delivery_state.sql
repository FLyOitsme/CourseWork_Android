ALTER TABLE notifications ADD COLUMN lease_until TIMESTAMP WITH TIME ZONE;
ALTER TABLE notifications ADD COLUMN delivered_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE notifications ADD COLUMN last_error VARCHAR(255);
ALTER TABLE notifications ADD COLUMN claim_token VARCHAR(64);
