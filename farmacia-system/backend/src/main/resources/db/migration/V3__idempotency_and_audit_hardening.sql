-- =====================================================================
-- V3: Idempotencia en Ventas (Idempotency-Key) e indices de Auditoria
-- Regla database-migrations-flyway: migraciones inmutables y aditivas
-- =====================================================================

ALTER TABLE sales
  ADD COLUMN IF NOT EXISTS idempotency_key VARCHAR(64);

CREATE UNIQUE INDEX IF NOT EXISTS uq_sales_idempotency_key
  ON sales (idempotency_key)
  WHERE idempotency_key IS NOT NULL;

CREATE INDEX IF NOT EXISTS ix_audit_action_date
  ON audit_log (action, created_at DESC);
