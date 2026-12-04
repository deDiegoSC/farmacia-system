-- =====================================================================
-- Sistema de Farmacia - Modelo de datos unificado v2.1 (PostgreSQL 16/18+)
-- Fuente de verdad. Reemplaza al modelo de 26 tablas y a la sección 3
-- de Arquitectura_Sistema_Farmacia_Moderno.md.
--
-- CONVENCIONES
--  * Stock siempre en unidad base (INTEGER). Nunca fracciones decimales.
--  * Dinero NUMERIC(12,2). Costos NUMERIC(14,4).
--  * Precio publico guardado CON IGV (price_incl_igv). La base imponible
--    se deriva en el backend (motor central de calculo) y se congela en
--    sale_items al vender.
--  * Datos derivados DECLARADOS (se mantienen en la misma transaccion):
--      stock_balances, *_balance_after, totales de cabeceras,
--      receivables.balance.
--  * Estados: TEXT + CHECK (mas simple que ENUM para migrar).
-- =====================================================================

CREATE EXTENSION IF NOT EXISTS pg_trgm;

-- ---------------------------------------------------------------------
-- D1. Organizacion, usuarios, cajas
-- ---------------------------------------------------------------------
CREATE TABLE branches (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  code VARCHAR(10) NOT NULL UNIQUE,
  name TEXT NOT NULL,
  ruc CHAR(11) NOT NULL,
  address TEXT,
  ubigeo CHAR(6),
  phone VARCHAR(20),
  sunat_establishment_code CHAR(4) NOT NULL DEFAULT '0000',
  is_active BOOLEAN NOT NULL DEFAULT TRUE
);

CREATE TABLE warehouses (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  branch_id BIGINT NOT NULL REFERENCES branches(id),
  code VARCHAR(10) NOT NULL,
  name TEXT NOT NULL,
  is_default_pos BOOLEAN NOT NULL DEFAULT FALSE,
  is_active BOOLEAN NOT NULL DEFAULT TRUE,
  UNIQUE (branch_id, code)
);
CREATE UNIQUE INDEX uq_warehouse_default_pos
  ON warehouses (branch_id) WHERE is_default_pos;

CREATE TABLE roles (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  code VARCHAR(20) NOT NULL UNIQUE,   -- ADMIN, QF, CAJERO, VENDEDOR, ALMACEN
  name TEXT NOT NULL
);

CREATE TABLE users (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  username VARCHAR(50) NOT NULL UNIQUE,
  password_hash TEXT NOT NULL,                 -- argon2id / bcrypt
  supervisor_pin_hash TEXT,                    -- argon2id / bcrypt; bloqueo por intentos en backend
  pin_failed_attempts SMALLINT NOT NULL DEFAULT 0,
  pin_locked_until TIMESTAMPTZ,
  full_name TEXT NOT NULL,
  dni CHAR(8),
  email TEXT,
  default_branch_id BIGINT REFERENCES branches(id),
  is_active BOOLEAN NOT NULL DEFAULT TRUE
);

CREATE TABLE user_roles (
  user_id BIGINT NOT NULL REFERENCES users(id),
  role_id BIGINT NOT NULL REFERENCES roles(id),
  PRIMARY KEY (user_id, role_id)
);

CREATE TABLE cash_registers (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  branch_id BIGINT NOT NULL REFERENCES branches(id),
  code VARCHAR(10) NOT NULL,
  name TEXT NOT NULL,
  printer_name TEXT,
  is_active BOOLEAN NOT NULL DEFAULT TRUE,
  UNIQUE (branch_id, code)
);

CREATE TABLE cash_sessions (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  cash_register_id BIGINT NOT NULL REFERENCES cash_registers(id),
  user_id BIGINT NOT NULL REFERENCES users(id),
  opened_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  closed_at TIMESTAMPTZ,
  opening_balance NUMERIC(12,2) NOT NULL DEFAULT 0,
  expected_cash NUMERIC(12,2),
  counted_cash NUMERIC(12,2),
  difference NUMERIC(12,2),
  status TEXT NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN','CLOSED'))
);
-- Dos indices: una caja con un solo turno abierto Y un cajero con un solo turno abierto
CREATE UNIQUE INDEX uq_open_session_per_register ON cash_sessions (cash_register_id) WHERE status = 'OPEN';
CREATE UNIQUE INDEX uq_open_session_per_user     ON cash_sessions (user_id)          WHERE status = 'OPEN';

-- ---------------------------------------------------------------------
-- D2. Catalogo farmaceutico
-- ---------------------------------------------------------------------
CREATE TABLE laboratories (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  code VARCHAR(20) NOT NULL UNIQUE,
  name TEXT NOT NULL,
  short_name TEXT,
  is_active BOOLEAN NOT NULL DEFAULT TRUE
);

CREATE TABLE active_ingredients (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  name TEXT NOT NULL UNIQUE,
  description TEXT
);

CREATE TABLE therapeutic_actions (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  name TEXT NOT NULL UNIQUE,
  description TEXT
);

CREATE TABLE pharmaceutical_forms (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  code VARCHAR(10) NOT NULL UNIQUE,
  name TEXT NOT NULL
);

CREATE TABLE units_of_measure (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  code VARCHAR(10) NOT NULL UNIQUE,        -- CAJA, BLISTER, TAB, FCO
  name TEXT NOT NULL,
  sunat_code VARCHAR(5) NOT NULL           -- NIU, BX, ...
);

-- Catalogo de afectacion al IGV: elimina la dependencia transitiva tax_type -> tax_rate
CREATE TABLE tax_types (
  code VARCHAR(15) PRIMARY KEY,            -- GRAVADO, EXONERADO, INAFECTO
  rate NUMERIC(5,2) NOT NULL,
  sunat_afectacion_code CHAR(2) NOT NULL   -- 10, 20, 30
);

CREATE TABLE products (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  sku VARCHAR(30) NOT NULL UNIQUE,
  name TEXT NOT NULL,
  laboratory_id BIGINT REFERENCES laboratories(id),
  therapeutic_action_id BIGINT REFERENCES therapeutic_actions(id),
  pharmaceutical_form_id BIGINT REFERENCES pharmaceutical_forms(id),
  base_unit_id BIGINT NOT NULL REFERENCES units_of_measure(id),
  allow_fraction BOOLEAN NOT NULL DEFAULT FALSE,
  tax_type_code VARCHAR(15) NOT NULL REFERENCES tax_types(code),
  max_discount_pct NUMERIC(5,2) NOT NULL DEFAULT 0 CHECK (max_discount_pct BETWEEN 0 AND 100),
  incentive_per_pack NUMERIC(10,2) NOT NULL DEFAULT 0,
  min_stock INTEGER NOT NULL DEFAULT 0,
  shelf_location TEXT,
  sanitary_registration TEXT,
  is_psychotropic BOOLEAN NOT NULL DEFAULT FALSE,
  requires_prescription BOOLEAN NOT NULL DEFAULT FALSE,
  moves_stock BOOLEAN NOT NULL DEFAULT TRUE,
  is_active BOOLEAN NOT NULL DEFAULT TRUE
);
CREATE INDEX ix_products_lab ON products (laboratory_id);
CREATE INDEX ix_products_action ON products (therapeutic_action_id);
CREATE INDEX ix_products_name_trgm ON products USING gin (name gin_trgm_ops);

-- Presentaciones: caja, blister, unidad... cada una con su factor y precio
CREATE TABLE product_presentations (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  product_id BIGINT NOT NULL REFERENCES products(id),
  unit_id BIGINT NOT NULL REFERENCES units_of_measure(id),
  factor_base INTEGER NOT NULL CHECK (factor_base >= 1),   -- unidades base por presentacion
  price_incl_igv NUMERIC(12,2) NOT NULL CHECK (price_incl_igv >= 0),
  is_default_sale BOOLEAN NOT NULL DEFAULT FALSE,
  is_active BOOLEAN NOT NULL DEFAULT TRUE,
  UNIQUE (product_id, unit_id)
);
CREATE UNIQUE INDEX uq_presentation_default ON product_presentations (product_id) WHERE is_default_sale;

CREATE TABLE product_barcodes (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  presentation_id BIGINT NOT NULL REFERENCES product_presentations(id),
  barcode VARCHAR(30) NOT NULL UNIQUE,
  is_active BOOLEAN NOT NULL DEFAULT TRUE
);
CREATE INDEX ix_barcodes_presentation ON product_barcodes (presentation_id);

CREATE TABLE product_active_ingredients (
  product_id BIGINT NOT NULL REFERENCES products(id),
  active_ingredient_id BIGINT NOT NULL REFERENCES active_ingredients(id),
  concentration TEXT,
  PRIMARY KEY (product_id, active_ingredient_id)
);
CREATE INDEX ix_pai_ingredient ON product_active_ingredients (active_ingredient_id);

CREATE TABLE price_history (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  presentation_id BIGINT NOT NULL REFERENCES product_presentations(id),
  old_price NUMERIC(12,2),
  new_price NUMERIC(12,2) NOT NULL,
  changed_by BIGINT NOT NULL REFERENCES users(id),
  changed_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- ---------------------------------------------------------------------
-- D3. Terceros
-- ---------------------------------------------------------------------
CREATE TABLE customers (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  doc_type CHAR(1) NOT NULL CHECK (doc_type IN ('0','1','4','6')),
  doc_number VARCHAR(15) NOT NULL,
  full_name TEXT NOT NULL,
  address TEXT,
  phone VARCHAR(20),
  email TEXT,
  credit_limit NUMERIC(12,2) NOT NULL DEFAULT 0,   -- la deuda se deriva de receivables
  is_active BOOLEAN NOT NULL DEFAULT TRUE,
  UNIQUE (doc_type, doc_number)
);

CREATE TABLE suppliers (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  ruc CHAR(11) NOT NULL UNIQUE,
  business_name TEXT NOT NULL,
  contact_name TEXT,
  phone VARCHAR(20),
  email TEXT,
  address TEXT,
  payment_terms_days INTEGER NOT NULL DEFAULT 0,
  is_active BOOLEAN NOT NULL DEFAULT TRUE
);

CREATE TABLE doctors (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  cmp_number VARCHAR(10) NOT NULL UNIQUE,
  full_name TEXT NOT NULL,
  specialty TEXT,
  is_active BOOLEAN NOT NULL DEFAULT TRUE
);

-- ---------------------------------------------------------------------
-- D4. Lotes, saldos, kardex
-- ---------------------------------------------------------------------
-- Identidad del lote: global por producto (no se duplica al transferir)
CREATE TABLE lots (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  product_id BIGINT NOT NULL REFERENCES products(id),
  lot_code VARCHAR(50) NOT NULL,
  expiration_date DATE NOT NULL,
  is_auto_generated BOOLEAN NOT NULL DEFAULT FALSE,
  UNIQUE (product_id, lot_code)
);
CREATE INDEX ix_lots_product_exp ON lots (product_id, expiration_date, id);

-- Existencia del lote por almacen
CREATE TABLE lot_stock (
  warehouse_id BIGINT NOT NULL REFERENCES warehouses(id),
  lot_id BIGINT NOT NULL REFERENCES lots(id),
  stock_initial INTEGER NOT NULL DEFAULT 0 CHECK (stock_initial >= 0),
  stock_base INTEGER NOT NULL DEFAULT 0 CHECK (stock_base >= 0),   -- sin stock negativo en el motor
  entry_date DATE NOT NULL DEFAULT CURRENT_DATE,
  unit_cost_entry NUMERIC(14,4),
  status TEXT NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','EXHAUSTED','EXPIRED','QUARANTINE')),
  PRIMARY KEY (warehouse_id, lot_id)
);
CREATE INDEX ix_lot_stock_available ON lot_stock (warehouse_id, lot_id) WHERE stock_base > 0;

-- Saldo por producto/almacen + costo promedio POR ALMACEN.
-- Es ademas el punto de bloqueo (SELECT ... FOR UPDATE) que serializa el kardex del producto.
CREATE TABLE stock_balances (
  warehouse_id BIGINT NOT NULL REFERENCES warehouses(id),
  product_id BIGINT NOT NULL REFERENCES products(id),
  stock_base INTEGER NOT NULL DEFAULT 0 CHECK (stock_base >= 0),
  avg_cost NUMERIC(14,4) NOT NULL DEFAULT 0,
  last_cost NUMERIC(14,4) NOT NULL DEFAULT 0,
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  PRIMARY KEY (warehouse_id, product_id)
);

CREATE TABLE inventory_movements (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  warehouse_id BIGINT NOT NULL REFERENCES warehouses(id),
  product_id BIGINT NOT NULL REFERENCES products(id),
  lot_id BIGINT NOT NULL REFERENCES lots(id),
  movement_type TEXT NOT NULL CHECK (movement_type IN
    ('OPENING','PURCHASE','ADJUST_IN','ADJUST_OUT','SALE','CREDIT_NOTE',
     'TRANSFER_IN','TRANSFER_OUT','SUPPLIER_RETURN','VOID_REVERSAL')),
  direction SMALLINT NOT NULL CHECK (direction IN (-1, 1)),
  quantity_base INTEGER NOT NULL CHECK (quantity_base > 0),
  unit_cost NUMERIC(14,4),
  lot_balance_after INTEGER NOT NULL CHECK (lot_balance_after >= 0),
  product_balance_after INTEGER NOT NULL CHECK (product_balance_after >= 0),
  reference_table TEXT,
  reference_id BIGINT,
  document_number TEXT,
  reverses_movement_id BIGINT REFERENCES inventory_movements(id),
  created_by BIGINT NOT NULL REFERENCES users(id),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  FOREIGN KEY (warehouse_id, lot_id) REFERENCES lot_stock (warehouse_id, lot_id),
  -- direction no puede contradecir al tipo de movimiento
  CHECK (
    (movement_type IN ('OPENING','PURCHASE','ADJUST_IN','CREDIT_NOTE','TRANSFER_IN') AND direction = 1) OR
    (movement_type IN ('ADJUST_OUT','SALE','TRANSFER_OUT','SUPPLIER_RETURN') AND direction = -1) OR
    (movement_type = 'VOID_REVERSAL')
  )
);
CREATE INDEX ix_mov_wh_prod_date ON inventory_movements (warehouse_id, product_id, created_at);
CREATE INDEX ix_mov_lot ON inventory_movements (lot_id, id);
CREATE INDEX ix_mov_ref ON inventory_movements (reference_table, reference_id);

-- Kardex inmutable: sin UPDATE ni DELETE. Las correcciones son filas de reversa.
CREATE FUNCTION trg_kardex_immutable() RETURNS trigger AS $$
BEGIN
  RAISE EXCEPTION 'inventory_movements es append-only: use un movimiento de reversa';
END; $$ LANGUAGE plpgsql;
CREATE TRIGGER kardex_no_update_delete
  BEFORE UPDATE OR DELETE ON inventory_movements
  FOR EACH ROW EXECUTE FUNCTION trg_kardex_immutable();
CREATE TRIGGER kardex_no_truncate
  BEFORE TRUNCATE ON inventory_movements
  FOR EACH STATEMENT EXECUTE FUNCTION trg_kardex_immutable();

CREATE TABLE stock_adjustments (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  warehouse_id BIGINT NOT NULL REFERENCES warehouses(id),
  adjustment_type TEXT NOT NULL CHECK (adjustment_type IN ('IN_08','OUT_09','OPENING_37')),
  document_number TEXT NOT NULL,
  reason TEXT NOT NULL,
  status TEXT NOT NULL DEFAULT 'CONFIRMED' CHECK (status IN ('CONFIRMED','VOIDED')),
  created_by BIGINT NOT NULL REFERENCES users(id),
  approved_by BIGINT REFERENCES users(id),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  UNIQUE (warehouse_id, adjustment_type, document_number)
);
CREATE TABLE stock_adjustment_items (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  adjustment_id BIGINT NOT NULL REFERENCES stock_adjustments(id),
  product_id BIGINT NOT NULL REFERENCES products(id),
  lot_id BIGINT NOT NULL REFERENCES lots(id),
  quantity_base INTEGER NOT NULL CHECK (quantity_base > 0),
  unit_cost NUMERIC(14,4)
);

-- Como el lote es global, la transferencia mueve existencia del MISMO lot_id
CREATE TABLE warehouse_transfers (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  source_warehouse_id BIGINT NOT NULL REFERENCES warehouses(id),
  target_warehouse_id BIGINT NOT NULL REFERENCES warehouses(id),
  requires_remission_guide BOOLEAN NOT NULL DEFAULT FALSE,   -- TRUE si cambia de sede (GRE)
  remission_guide_number TEXT,
  status TEXT NOT NULL DEFAULT 'SENT' CHECK (status IN ('SENT','RECEIVED','CANCELLED')),
  created_by BIGINT NOT NULL REFERENCES users(id),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  received_at TIMESTAMPTZ,
  CHECK (source_warehouse_id <> target_warehouse_id)
);
CREATE TABLE warehouse_transfer_items (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  transfer_id BIGINT NOT NULL REFERENCES warehouse_transfers(id),
  product_id BIGINT NOT NULL REFERENCES products(id),
  lot_id BIGINT NOT NULL REFERENCES lots(id),
  quantity_base INTEGER NOT NULL CHECK (quantity_base > 0)
);

CREATE TABLE inventory_counts (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  warehouse_id BIGINT NOT NULL REFERENCES warehouses(id),
  laboratory_id BIGINT REFERENCES laboratories(id),
  blind_count BOOLEAN NOT NULL DEFAULT TRUE,
  status TEXT NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN','CLOSED','APPLIED')),
  created_by BIGINT NOT NULL REFERENCES users(id),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE TABLE inventory_count_items (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  count_id BIGINT NOT NULL REFERENCES inventory_counts(id),
  product_id BIGINT NOT NULL REFERENCES products(id),
  lot_id BIGINT REFERENCES lots(id),
  counted_by BIGINT REFERENCES users(id),
  system_stock_base INTEGER,        -- foto del sistema al abrir el conteo
  counted_stock_base INTEGER,
  difference_base INTEGER GENERATED ALWAYS AS (counted_stock_base - system_stock_base) STORED
);

-- ---------------------------------------------------------------------
-- D5. Compras y devoluciones a proveedor
-- ---------------------------------------------------------------------
CREATE TABLE purchases (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  warehouse_id BIGINT NOT NULL REFERENCES warehouses(id),
  supplier_id BIGINT NOT NULL REFERENCES suppliers(id),
  doc_type TEXT NOT NULL CHECK (doc_type IN ('FACTURA','BOLETA','GUIA')),
  series VARCHAR(10) NOT NULL,
  number VARCHAR(20) NOT NULL,
  issue_date DATE NOT NULL,
  arrival_date DATE,
  currency CHAR(3) NOT NULL DEFAULT 'PEN' CHECK (currency IN ('PEN','USD')),
  exchange_rate NUMERIC(8,4) NOT NULL DEFAULT 1,
  subtotal NUMERIC(12,2) NOT NULL,
  discount_total NUMERIC(12,2) NOT NULL DEFAULT 0,
  igv_total NUMERIC(12,2) NOT NULL,
  total NUMERIC(12,2) NOT NULL,
  status TEXT NOT NULL DEFAULT 'CONFIRMED' CHECK (status IN ('DRAFT','CONFIRMED','VOIDED')),
  created_by BIGINT NOT NULL REFERENCES users(id),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX uq_purchase_doc ON purchases (supplier_id, doc_type, series, number) WHERE status = 'CONFIRMED';

CREATE TABLE purchase_items (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  purchase_id BIGINT NOT NULL REFERENCES purchases(id),
  product_id BIGINT NOT NULL REFERENCES products(id),
  lot_id BIGINT NOT NULL REFERENCES lots(id),
  presentation_id BIGINT NOT NULL REFERENCES product_presentations(id),
  quantity_purchased INTEGER NOT NULL CHECK (quantity_purchased >= 0),
  quantity_bonus INTEGER NOT NULL DEFAULT 0 CHECK (quantity_bonus >= 0),
  total_quantity_base INTEGER NOT NULL CHECK (total_quantity_base > 0),
  unit_price NUMERIC(14,4) NOT NULL,
  discount_1_pct NUMERIC(5,2) NOT NULL DEFAULT 0,
  discount_2_pct NUMERIC(5,2) NOT NULL DEFAULT 0,
  net_line_total NUMERIC(12,2) NOT NULL,
  previous_avg_cost NUMERIC(14,4),   -- solo auditoria; NO se usa para revertir (se recalcula desde el kardex)
  new_avg_cost NUMERIC(14,4)
);

-- Devolucion / canje de vencidos al proveedor
CREATE TABLE supplier_returns (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  warehouse_id BIGINT NOT NULL REFERENCES warehouses(id),
  supplier_id BIGINT NOT NULL REFERENCES suppliers(id),
  reason TEXT NOT NULL CHECK (reason IN ('EXPIRED','DAMAGED','RECALL','OTHER')),
  document_number TEXT,
  status TEXT NOT NULL DEFAULT 'CONFIRMED' CHECK (status IN ('CONFIRMED','VOIDED')),
  created_by BIGINT NOT NULL REFERENCES users(id),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE TABLE supplier_return_items (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  return_id BIGINT NOT NULL REFERENCES supplier_returns(id),
  product_id BIGINT NOT NULL REFERENCES products(id),
  lot_id BIGINT NOT NULL REFERENCES lots(id),
  quantity_base INTEGER NOT NULL CHECK (quantity_base > 0),
  unit_cost NUMERIC(14,4)
);

-- ---------------------------------------------------------------------
-- D6. Preventa, ventas, pagos
-- ---------------------------------------------------------------------
CREATE TABLE orders (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  branch_id BIGINT NOT NULL REFERENCES branches(id),
  warehouse_id BIGINT NOT NULL REFERENCES warehouses(id),
  ticket_number VARCHAR(10) NOT NULL,
  order_date DATE NOT NULL DEFAULT CURRENT_DATE,
  customer_id BIGINT REFERENCES customers(id),
  seller_id BIGINT NOT NULL REFERENCES users(id),
  total NUMERIC(12,2) NOT NULL DEFAULT 0,
  status TEXT NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING','BILLED','CANCELLED','EXPIRED')),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  UNIQUE (branch_id, order_date, ticket_number)
);
CREATE TABLE order_items (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  order_id BIGINT NOT NULL REFERENCES orders(id),
  product_id BIGINT NOT NULL REFERENCES products(id),
  presentation_id BIGINT NOT NULL REFERENCES product_presentations(id),
  quantity_display INTEGER NOT NULL CHECK (quantity_display > 0),
  conversion_factor INTEGER NOT NULL CHECK (conversion_factor >= 1),
  quantity_base INTEGER NOT NULL CHECK (quantity_base > 0),
  unit_price_incl_igv NUMERIC(12,2) NOT NULL,   -- precio visto por el vendedor; se revalida en caja
  discount_amount NUMERIC(12,2) NOT NULL DEFAULT 0,
  line_total NUMERIC(12,2) NOT NULL
);

-- Series por sucursal y, opcionalmente, por caja (B001, B002...) para reducir contencion
CREATE TABLE document_series (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  branch_id BIGINT NOT NULL REFERENCES branches(id),
  cash_register_id BIGINT REFERENCES cash_registers(id),
  doc_type TEXT NOT NULL CHECK (doc_type IN ('BOLETA','FACTURA','NOTA_CREDITO','NOTA_VENTA')),
  series CHAR(4) NOT NULL,
  current_number INTEGER NOT NULL DEFAULT 0,
  is_active BOOLEAN NOT NULL DEFAULT TRUE,
  UNIQUE (branch_id, doc_type, series)
);

CREATE TABLE sales (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  branch_id BIGINT NOT NULL REFERENCES branches(id),
  warehouse_id BIGINT NOT NULL REFERENCES warehouses(id),
  cash_session_id BIGINT NOT NULL REFERENCES cash_sessions(id),
  order_id BIGINT REFERENCES orders(id),
  doc_type TEXT NOT NULL CHECK (doc_type IN ('BOLETA','FACTURA','NOTA_CREDITO','NOTA_VENTA')),
  series CHAR(4) NOT NULL,
  number INTEGER NOT NULL,
  customer_id BIGINT NOT NULL REFERENCES customers(id),
  seller_id BIGINT REFERENCES users(id),
  cashier_id BIGINT NOT NULL REFERENCES users(id),
  reference_sale_id BIGINT REFERENCES sales(id),            -- NC -> comprobante original
  credit_note_reason CHAR(2),                                -- catalogo SUNAT 09 (01 anulacion, 06 devolucion total...)
  taxable_amount NUMERIC(12,2) NOT NULL DEFAULT 0,
  exempt_amount NUMERIC(12,2) NOT NULL DEFAULT 0,
  unaffected_amount NUMERIC(12,2) NOT NULL DEFAULT 0,
  igv_amount NUMERIC(12,2) NOT NULL DEFAULT 0,
  discount_total NUMERIC(12,2) NOT NULL DEFAULT 0,
  total NUMERIC(12,2) NOT NULL,
  status TEXT NOT NULL DEFAULT 'CONFIRMED' CHECK (status IN ('CONFIRMED','VOIDED','CREDITED')),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  UNIQUE (branch_id, doc_type, series, number),
  CHECK (doc_type <> 'NOTA_CREDITO' OR (reference_sale_id IS NOT NULL AND credit_note_reason IS NOT NULL))
);
CREATE INDEX ix_sales_created ON sales (created_at, status);
CREATE INDEX ix_sales_order ON sales (order_id);
CREATE INDEX ix_sales_customer ON sales (customer_id, created_at);

CREATE TABLE sale_items (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  sale_id BIGINT NOT NULL REFERENCES sales(id),
  product_id BIGINT NOT NULL REFERENCES products(id),
  presentation_id BIGINT NOT NULL REFERENCES product_presentations(id),
  unit_label VARCHAR(10) NOT NULL,                 -- snapshot: 'CAJA', 'TAB'
  quantity_display INTEGER NOT NULL CHECK (quantity_display > 0),
  conversion_factor INTEGER NOT NULL CHECK (conversion_factor >= 1),
  quantity_base INTEGER NOT NULL CHECK (quantity_base > 0),
  unit_price_incl_igv NUMERIC(12,2) NOT NULL,
  tax_type_code VARCHAR(15) NOT NULL REFERENCES tax_types(code),
  tax_rate NUMERIC(5,2) NOT NULL,                  -- snapshot de la tasa vigente al vender
  taxable_amount NUMERIC(12,2) NOT NULL DEFAULT 0,
  igv_amount NUMERIC(12,2) NOT NULL DEFAULT 0,
  discount_amount NUMERIC(12,2) NOT NULL DEFAULT 0,
  line_total NUMERIC(12,2) NOT NULL,
  unit_cost_snapshot NUMERIC(14,4) NOT NULL,       -- costo promedio por unidad base al vender
  incentive_earned NUMERIC(10,2) NOT NULL DEFAULT 0
);
CREATE INDEX ix_sale_items_sale ON sale_items (sale_id);
CREATE INDEX ix_sale_items_product ON sale_items (product_id);

-- Reemplazo relacional de LOTESDET
CREATE TABLE sale_item_lots (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  sale_item_id BIGINT NOT NULL REFERENCES sale_items(id),
  lot_id BIGINT NOT NULL REFERENCES lots(id),
  warehouse_id BIGINT NOT NULL REFERENCES warehouses(id),
  quantity_base INTEGER NOT NULL CHECK (quantity_base > 0),
  UNIQUE (sale_item_id, lot_id),
  FOREIGN KEY (warehouse_id, lot_id) REFERENCES lot_stock (warehouse_id, lot_id)
);

CREATE TABLE sale_payments (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  sale_id BIGINT NOT NULL REFERENCES sales(id),
  payment_method TEXT NOT NULL CHECK (payment_method IN
    ('CASH','YAPE','PLIN','CARD_POS','TRANSFER','CREDIT','CREDIT_NOTE')),
  amount NUMERIC(12,2) NOT NULL CHECK (amount > 0),
  cash_received NUMERIC(12,2),
  cash_change NUMERIC(12,2),
  reference_code TEXT
);

-- Libro de psicotropicos / estupefacientes (obligacion legal)
CREATE TABLE psychotropic_register (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  sale_item_id BIGINT NOT NULL UNIQUE REFERENCES sale_items(id),
  doctor_id BIGINT NOT NULL REFERENCES doctors(id),
  prescription_code TEXT NOT NULL,
  prescription_date DATE,
  patient_name TEXT NOT NULL,
  patient_doc_number VARCHAR(15),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- ---------------------------------------------------------------------
-- D7. Credito y cuentas por pagar
-- ---------------------------------------------------------------------
CREATE TABLE receivables (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  customer_id BIGINT NOT NULL REFERENCES customers(id),
  sale_id BIGINT NOT NULL REFERENCES sales(id),
  original_amount NUMERIC(12,2) NOT NULL,
  balance NUMERIC(12,2) NOT NULL CHECK (balance >= 0),
  due_date DATE,
  status TEXT NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN','PAID','VOIDED'))
);
CREATE INDEX ix_receivables_customer ON receivables (customer_id) WHERE status = 'OPEN';
CREATE TABLE receivable_payments (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  receivable_id BIGINT NOT NULL REFERENCES receivables(id),
  cash_session_id BIGINT REFERENCES cash_sessions(id),
  payment_method TEXT NOT NULL CHECK (payment_method IN ('CASH','YAPE','PLIN','CARD_POS','TRANSFER')),
  amount NUMERIC(12,2) NOT NULL CHECK (amount > 0),
  paid_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  received_by BIGINT NOT NULL REFERENCES users(id)
);

CREATE TABLE payables (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  supplier_id BIGINT NOT NULL REFERENCES suppliers(id),
  purchase_id BIGINT NOT NULL REFERENCES purchases(id),
  original_amount NUMERIC(12,2) NOT NULL,
  balance NUMERIC(12,2) NOT NULL CHECK (balance >= 0),
  due_date DATE,
  status TEXT NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN','PAID','VOIDED'))
);
CREATE TABLE payable_payments (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  payable_id BIGINT NOT NULL REFERENCES payables(id),
  amount NUMERIC(12,2) NOT NULL CHECK (amount > 0),
  payment_method TEXT NOT NULL,
  reference_code TEXT,
  paid_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  paid_by BIGINT NOT NULL REFERENCES users(id)
);

-- ---------------------------------------------------------------------
-- D8. SUNAT: envios (comprobante individual, resumen diario, comunicacion de baja)
-- ---------------------------------------------------------------------
CREATE TABLE sunat_submissions (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  branch_id BIGINT NOT NULL REFERENCES branches(id),
  kind TEXT NOT NULL CHECK (kind IN ('DOCUMENT','DAILY_SUMMARY','VOID_COMMUNICATION')),
  reference_date DATE NOT NULL,
  xml_filename TEXT,
  xml_hash TEXT,
  ticket TEXT,                          -- ticket SUNAT/OSE para consulta asincrona
  cdr_code TEXT,
  cdr_description TEXT,
  status TEXT NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING','SENT','ACCEPTED','OBSERVED','REJECTED')),
  retry_count INTEGER NOT NULL DEFAULT 0,
  last_sent_at TIMESTAMPTZ,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_submissions_pending ON sunat_submissions (status, created_at) WHERE status IN ('PENDING','SENT');

-- Un comprobante puede aparecer en varios envios (alta en el resumen, luego baja)
-- Regla de backend: NOTA_VENTA nunca entra aqui.
CREATE TABLE sunat_submission_items (
  submission_id BIGINT NOT NULL REFERENCES sunat_submissions(id),
  sale_id BIGINT NOT NULL REFERENCES sales(id),
  action TEXT NOT NULL CHECK (action IN ('ADD','CANCEL')),
  PRIMARY KEY (submission_id, sale_id, action)
);

-- ---------------------------------------------------------------------
-- D9. Auditoria
-- ---------------------------------------------------------------------
CREATE TABLE audit_log (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  user_id BIGINT REFERENCES users(id),
  authorized_by BIGINT REFERENCES users(id),     -- supervisor que uso su PIN
  action TEXT NOT NULL,                          -- PRICE_CHANGE, VOID_SALE, DISCOUNT_OVERRIDE, ADJUSTMENT...
  entity_table TEXT NOT NULL,
  entity_id BIGINT,
  old_value JSONB,
  new_value JSONB,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_audit_entity ON audit_log (entity_table, entity_id);
CREATE INDEX ix_audit_date ON audit_log (created_at);

-- ---------------------------------------------------------------------
-- Semillas minimas operativas
-- ---------------------------------------------------------------------
INSERT INTO tax_types (code, rate, sunat_afectacion_code) VALUES
  ('GRAVADO', 18.00, '10'),
  ('EXONERADO', 0.00, '20'),
  ('INAFECTO', 0.00, '30');

INSERT INTO roles (code, name) VALUES
  ('ADMIN', 'Administrador del Sistema'),
  ('QF', 'Quimico Farmaceutico / Director Tecnico'),
  ('CAJERO', 'Cajero de Punto de Venta'),
  ('VENDEDOR', 'Vendedor de Mostrador / Preventa'),
  ('ALMACEN', 'Encargado de Almacen y Compras');

INSERT INTO customers (doc_type, doc_number, full_name) VALUES
  ('0', '00000000', 'CLIENTE VARIOS');

INSERT INTO units_of_measure (code, name, sunat_code) VALUES
  ('UND', 'Unidad / Tableta / Capsula', 'NIU'),
  ('BLIS', 'Blister', 'NIU'),
  ('CAJA', 'Caja', 'BX'),
  ('FCO', 'Frasco', 'NIU'),
  ('AMP', 'Ampolla', 'NIU'),
  ('TUBO', 'Tubo', 'NIU'),
  ('SOB', 'Sobre', 'NIU');

INSERT INTO pharmaceutical_forms (code, name) VALUES
  ('TAB', 'Tableta / Comprimido'),
  ('CAP', 'Capsula'),
  ('JAR', 'Jarabe / Suspension Oral'),
  ('INY', 'Inyectable / Ampolla'),
  ('CRE', 'Crema / Unguento Topico'),
  ('GOT', 'Gotas Oftalmicas / Orales');
