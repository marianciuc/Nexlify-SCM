-- HoS remedies (EU 561/2006, HoursOfServiceCheck + hos.CrewPlanner): a trip over the solo day is planned with an
-- overnight rest (11 h, reducible to 9 h ≤ 3×/week; 9 h driving, 10 h ≤ 2×/week) or a double crew (≤ 20 h driving in
-- 30 h) instead of being rejected. Forward-only; existing trips are solo.
ALTER TABLE trips ADD COLUMN crew_mode VARCHAR(16) NOT NULL DEFAULT 'SOLO'
    CHECK (crew_mode IN ('SOLO', 'OVERNIGHT_REST', 'DOUBLE_CREW'));
ALTER TABLE trips ADD COLUMN rest_minutes INT NOT NULL DEFAULT 0 CHECK (rest_minutes >= 0);
ALTER TABLE trips ADD COLUMN rest_plan TEXT;
ALTER TABLE trips ADD COLUMN crew_extra_cost NUMERIC(15, 2) NOT NULL DEFAULT 0 CHECK (crew_extra_cost >= 0);
