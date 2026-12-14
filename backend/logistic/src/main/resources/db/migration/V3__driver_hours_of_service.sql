-- BL-55 / WP-33: driver working time in the plan (vault 38 §3, HoursOfServiceCheck): mandatory 45 min breaks after
-- 4.5 h of driving, driving ≤ 9 h, shift ≤ 13 h (overtime above 10 h × 1.5).
ALTER TABLE trips ADD COLUMN break_minutes INT NOT NULL DEFAULT 0 CHECK (break_minutes >= 0);
ALTER TABLE trips ADD COLUMN driving_minutes INT CHECK (driving_minutes >= 0);
ALTER TABLE trip_stops ADD COLUMN break_before_min INT NOT NULL DEFAULT 0 CHECK (break_before_min >= 0);
