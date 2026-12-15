-- platform-commons: FAILED outbox events. Repeatable, because the services are already past V0_x (a new V0_4 would be
-- an out-of-order migration for them). Runs after the versioned migrations, schema-agnostic like V0_1.

-- The relay looks up "is an earlier event of this topic and key FAILED" for every pending row; FAILED rows are rare.
CREATE INDEX IF NOT EXISTS ix_outbox_events_failed ON outbox_events (topic, message_key, seq) WHERE status = 'FAILED';

-- Operator's replay, after the cause is fixed: puts FAILED events (all, or one) back to PENDING. id and seq stay, so
-- consumers still recognise a duplicate and the events keep their place in front of the later ones of the aggregate.
--   SET search_path TO orders; SELECT outbox_replay_failed();
CREATE OR REPLACE FUNCTION outbox_replay_failed(p_event_id UUID DEFAULT NULL) RETURNS INTEGER
    LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
DECLARE
    replayed INTEGER;
BEGIN
    UPDATE outbox_events SET status = 'PENDING', attempts = 0
    WHERE status = 'FAILED' AND (p_event_id IS NULL OR id = p_event_id);
    GET DIAGNOSTICS replayed = ROW_COUNT;
    RETURN replayed;
END
$$;
