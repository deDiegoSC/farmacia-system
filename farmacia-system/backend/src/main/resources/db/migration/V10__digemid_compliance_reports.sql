-- =====================================================================
-- V10: Reportes Regulatorios DIGEMID / DIRIS / DIRESA / CENAFyT
-- =====================================================================

-- 1. Codigo de catalogo DIGEMID (OPPF D.S. N. 014-2011-SA) en productos
ALTER TABLE products
  ADD COLUMN IF NOT EXISTS digemid_code VARCHAR(20);

CREATE INDEX IF NOT EXISTS ix_products_digemid_code
  ON products (digemid_code)
  WHERE digemid_code IS NOT NULL;

-- 2. Farmacovigilancia y Tecnovigilancia (eReporting DIGEMID / CENAFyT)
CREATE TABLE IF NOT EXISTS pharmacovigilance_reports (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  branch_id BIGINT NOT NULL REFERENCES branches(id),
  report_type TEXT NOT NULL CHECK (report_type IN ('SRAM', 'TECNOVIGILANCIA')),
  event_date DATE NOT NULL,
  patient_initials VARCHAR(20) NOT NULL,
  patient_age SMALLINT CHECK (patient_age IS NULL OR (patient_age >= 0 AND patient_age <= 120)),
  patient_sex VARCHAR(10) CHECK (patient_sex IS NULL OR patient_sex IN ('M', 'F', 'NO_ESP')),
  product_id BIGINT REFERENCES products(id),
  product_name_snapshot TEXT NOT NULL,
  lot_code VARCHAR(50),
  sanitary_registration TEXT,
  severity TEXT NOT NULL DEFAULT 'LEVE' CHECK (severity IN ('LEVE', 'MODERADA', 'GRAVE')),
  adverse_event_description TEXT NOT NULL,
  action_taken TEXT,
  ereporting_code VARCHAR(60),
  status TEXT NOT NULL DEFAULT 'BORRADOR' CHECK (status IN ('BORRADOR', 'NOTIFICADO', 'SEGUIMIENTO')),
  reported_at TIMESTAMPTZ,
  created_by BIGINT NOT NULL REFERENCES users(id),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS ix_pharmacovig_branch_date
  ON pharmacovigilance_reports (branch_id, event_date DESC);

-- 3. Saldos Descartables y Bajas (DIRIS / DIRESA / GERESA)
CREATE TABLE IF NOT EXISTS disposal_records (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  branch_id BIGINT NOT NULL REFERENCES branches(id),
  warehouse_id BIGINT NOT NULL REFERENCES warehouses(id),
  disposal_type TEXT NOT NULL CHECK (disposal_type IN ('CONTROLADO_ENTREGA_DIRIS', 'DESTRUCCION_VENCIDO', 'DETERIORO_MERMA', 'BAJA_PRODUCTO')),
  product_id BIGINT NOT NULL REFERENCES products(id),
  lot_id BIGINT REFERENCES lots(id),
  lot_code_snapshot VARCHAR(50),
  expiration_date_snapshot DATE,
  quantity_base INTEGER NOT NULL CHECK (quantity_base > 0),
  is_controlled BOOLEAN NOT NULL DEFAULT FALSE,
  reason TEXT NOT NULL,
  act_number VARCHAR(60),
  entity_name TEXT,
  status TEXT NOT NULL DEFAULT 'PENDIENTE' CHECK (status IN ('PENDIENTE', 'ENTREGADO_DIRIS', 'DESTRUIDO')),
  disposal_date DATE NOT NULL DEFAULT CURRENT_DATE,
  authorized_by BIGINT REFERENCES users(id),
  created_by BIGINT NOT NULL REFERENCES users(id),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS ix_disposal_branch_date
  ON disposal_records (branch_id, disposal_date DESC);

-- 4. Comunicaciones de Cambios Administrativos (DIRIS / DIRESA / GERESA)
CREATE TABLE IF NOT EXISTS admin_regulatory_changes (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  branch_id BIGINT NOT NULL REFERENCES branches(id),
  change_type TEXT NOT NULL CHECK (change_type IN (
    'CAMBIO_DIRECTOR_TECNICO',
    'RENUNCIA_DIRECTOR_TECNICO',
    'CAMBIO_HORARIO',
    'MODIFICACION_AREAS',
    'CIERRE_TEMPORAL',
    'CIERRE_DEFINITIVO',
    'OTRO'
  )),
  effective_date DATE NOT NULL,
  entity_name TEXT NOT NULL,
  expedient_number VARCHAR(60),
  qf_name TEXT,
  qf_cqfp VARCHAR(20),
  summary TEXT NOT NULL,
  status TEXT NOT NULL DEFAULT 'PENDIENTE' CHECK (status IN ('PENDIENTE', 'PRESENTADO', 'APROBADO')),
  created_by BIGINT NOT NULL REFERENCES users(id),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS ix_admin_reg_changes_branch
  ON admin_regulatory_changes (branch_id, effective_date DESC);

-- 5. Privilegios minimos operativos para el rol runtime sosfar_app
DO $$
BEGIN
  IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'sosfar_app') THEN
    EXECUTE 'GRANT SELECT, INSERT, UPDATE ON TABLE pharmacovigilance_reports TO sosfar_app';
    EXECUTE 'GRANT SELECT, INSERT, UPDATE ON TABLE disposal_records TO sosfar_app';
    EXECUTE 'GRANT SELECT, INSERT, UPDATE ON TABLE admin_regulatory_changes TO sosfar_app';
    EXECUTE 'GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO sosfar_app';
  END IF;
END
$$;
