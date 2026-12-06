-- =====================================================================
-- V11: Secuencias atomicas diarias SUNAT (RC/RA) y conciliacion de anulaciones
-- =====================================================================

-- 1. Tabla atomica para correlativos diarios por sede/tipo/fecha (evita colisiones COUNT(*)+1 o subId%1000)
CREATE TABLE IF NOT EXISTS sunat_daily_sequences (
  branch_id      BIGINT NOT NULL REFERENCES branches(id),
  doc_kind       VARCHAR(10) NOT NULL CHECK (doc_kind IN ('RC', 'RA')),
  reference_date DATE NOT NULL,
  current_seq    INTEGER NOT NULL DEFAULT 0,
  PRIMARY KEY (branch_id, doc_kind, reference_date)
);

-- 2. Trazabilidad de sesion de caja donde se realiza una anulacion interna (ej. NOTA_VENTA entre turnos)
ALTER TABLE sales
  ADD COLUMN IF NOT EXISTS voided_cash_session_id BIGINT REFERENCES cash_sessions(id);

-- 3. Privilegios minimos operativos para el rol runtime sosfar_app
DO $$
BEGIN
  IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'sosfar_app') THEN
    EXECUTE 'GRANT SELECT, INSERT, UPDATE ON TABLE sunat_daily_sequences TO sosfar_app';
  END IF;
END
$$;
