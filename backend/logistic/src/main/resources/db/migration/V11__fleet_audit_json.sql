-- WS-6: the change history lists the changed fields in the order of the DTO; JSONB re-sorts keys, JSON keeps them.
-- Nothing queries inside these columns. (V9 is immutable once applied, so the type change lives here.)
ALTER TABLE fleet_audit
    ALTER COLUMN before TYPE JSON USING before::json,
    ALTER COLUMN after  TYPE JSON USING after::json;
