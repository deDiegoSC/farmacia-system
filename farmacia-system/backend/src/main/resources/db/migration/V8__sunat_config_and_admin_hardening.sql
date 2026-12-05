-- V8: Configuracion segura de Facturacion Electronica SUNAT/OSE por sede y certificado digital cifrado

CREATE TABLE sunat_billing_config (
    id                      BIGSERIAL PRIMARY KEY,
    branch_id               BIGINT NOT NULL UNIQUE REFERENCES branches(id),
    billing_mode            VARCHAR(20) NOT NULL DEFAULT 'SIMULATED'
                                CHECK (billing_mode IN ('SIMULATED', 'SUNAT_BETA', 'SUNAT_PROD', 'OSE_PROD')),
    endpoint_url            VARCHAR(300),
    sol_user                VARCHAR(120),
    sol_password_enc        TEXT,
    cert_source             VARCHAR(20) NOT NULL DEFAULT 'DB_ENCRYPTED'
                                CHECK (cert_source IN ('DB_ENCRYPTED', 'ENV_FILE')),
    cert_filename           VARCHAR(200),
    cert_p12_enc            BYTEA,
    cert_password_enc       TEXT,
    cert_subject            VARCHAR(300),
    cert_serial             VARCHAR(120),
    cert_valid_from         TIMESTAMPTZ,
    cert_valid_to           TIMESTAMPTZ,
    cert_thumbprint_sha256  VARCHAR(64),
    updated_by              BIGINT REFERENCES users(id),
    updated_at              TIMESTAMPTZ NOT NULL DEFAULT now()
);

INSERT INTO sunat_billing_config (branch_id, billing_mode, endpoint_url, cert_source)
SELECT id, 'SIMULATED', 'https://e-beta.sunat.gob.pe/ol-ti-itcpfegem-beta/billService', 'DB_ENCRYPTED'
FROM branches
WHERE id = 1
ON CONFLICT (branch_id) DO NOTHING;
