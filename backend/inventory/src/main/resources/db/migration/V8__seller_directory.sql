-- Company directory fed by user-events (CompanyRegistered/Verified/Blocked/Unblocked); seed rows are the baseline.
ALTER TABLE seller_profiles ADD COLUMN blocked BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE seller_profiles ADD COLUMN capabilities VARCHAR(64) NOT NULL DEFAULT 'SELL';
ALTER TABLE seller_profiles ADD COLUMN updated_at TIMESTAMPTZ;
