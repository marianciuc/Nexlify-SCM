-- NBP table A exchange rates (WS-9): one row per source (MOCK/LIVE), currency and day. A published rate never changes;
-- published = FALSE records a finished day without a table (weekend, holiday) so it is not asked for again.
CREATE TABLE fx_rates
(
    source     VARCHAR(4)  NOT NULL CHECK (source IN ('MOCK', 'LIVE')),
    currency   VARCHAR(3)  NOT NULL,
    rate_date  DATE        NOT NULL,
    published  BOOLEAN     NOT NULL,
    mid        NUMERIC(14, 6),
    table_no   VARCHAR(32),
    fetched_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (source, currency, rate_date),
    CHECK (published = (mid IS NOT NULL))
);
