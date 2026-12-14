-- WS-6 §5.7: driver profiles built from user-events. account_event_at is the occurredAt of the last user event applied
-- to the profile, so a replayed or reordered older event never overrides a newer state; categories are the driving
-- licence categories the manager keeps on the driver card (comma separated, e.g. "B,C").
ALTER TABLE drivers ADD COLUMN account_event_at TIMESTAMPTZ,
                    ADD COLUMN categories VARCHAR(64) NOT NULL DEFAULT '';
