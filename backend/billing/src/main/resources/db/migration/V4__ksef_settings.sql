-- WS-3 Task 10: per-company KSeF settings. The certificate and private key of the company's KSeF TEST seal are stored
-- only as AES-256-GCM ciphertext (base64 iv|ct) under BILLING_KSEF_MASTER_KEY; the fingerprint and validity are plain.
-- One row per company, created on the first PUT (or by the first credentials request); no row means "KSeF off".
CREATE TABLE ksef_settings (
    company_id              UUID         PRIMARY KEY,
    enabled                 BOOLEAN      NOT NULL DEFAULT false,
    environment             VARCHAR(8)   NOT NULL DEFAULT 'TEST',
    context_nip             VARCHAR(10),
    send_without_nip        BOOLEAN      NOT NULL DEFAULT false,
    certificate_enc         TEXT,
    private_key_enc         TEXT,
    certificate_fingerprint VARCHAR(64),
    certificate_valid_to    TIMESTAMPTZ,
    last_check_at           TIMESTAMPTZ,
    last_check_ok           BOOLEAN,
    last_check_message      VARCHAR(512),
    updated_at              TIMESTAMPTZ,
    updated_by              VARCHAR(255),
    version                 BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT chk_ksef_settings_environment CHECK (environment = 'TEST')
);
