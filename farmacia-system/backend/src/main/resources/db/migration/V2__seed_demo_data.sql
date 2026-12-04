-- =====================================================================
-- V2: Datos semilla operativos para pruebas inmediatas del POS y Almacen
-- =====================================================================

-- 1. Sede Principal, Almacenes y Caja 01
INSERT INTO branches (code, name, ruc, address, ubigeo, phone, sunat_establishment_code)
VALUES ('001', 'FARMACIA CENTRAL - SEDE PRINCIPAL', '20600000001', 'AV. PRINCIPAL 123 - LIMA', '150101', '01-5551234', '0000');

INSERT INTO warehouses (branch_id, code, name, is_default_pos)
VALUES
  (1, 'ALM-POS', 'Almacen Mostrador (Ventas POS)', TRUE),
  (1, 'ALM-CEN', 'Almacen Principal (Trastienda)', FALSE);

INSERT INTO cash_registers (branch_id, code, name, printer_name)
VALUES (1, 'CAJA-01', 'Caja Principal 01', 'EPSON_TM_T20III');

INSERT INTO document_series (branch_id, cash_register_id, doc_type, series, current_number)
VALUES
  (1, 1, 'BOLETA', 'B001', 0),
  (1, 1, 'FACTURA', 'F001', 0),
  (1, 1, 'NOTA_VENTA', 'NV01', 0),
  (1, 1, 'NOTA_CREDITO', 'BC01', 0);

-- 2. Usuarios base (password demo: admin123 / PIN supervisor: 1234)
INSERT INTO users (username, password_hash, supervisor_pin_hash, full_name, dni, default_branch_id)
VALUES
  ('admin', '$2a$10$7EqJtq98hPqEX7fNZaFWoOhi5/be9T4S.u9c1/8e6B2/3.5/9.1a2', '1234', 'Administrador General', '40000001', 1),
  ('qf', '$2a$10$7EqJtq98hPqEX7fNZaFWoOhi5/be9T4S.u9c1/8e6B2/3.5/9.1a2', '1234', 'Q.F. Director Tecnico', '40000002', 1),
  ('cajero1', '$2a$10$7EqJtq98hPqEX7fNZaFWoOhi5/be9T4S.u9c1/8e6B2/3.5/9.1a2', NULL, 'Cajero Turno Manana', '40000003', 1),
  ('vendedor1', '$2a$10$7EqJtq98hPqEX7fNZaFWoOhi5/be9T4S.u9c1/8e6B2/3.5/9.1a2', NULL, 'Vendedor Mostrador 01', '40000004', 1);

INSERT INTO user_roles (user_id, role_id)
SELECT u.id, r.id FROM users u JOIN roles r ON
  (u.username = 'admin' AND r.code = 'ADMIN') OR
  (u.username = 'qf' AND r.code = 'QF') OR
  (u.username = 'cajero1' AND r.code = 'CAJERO') OR
  (u.username = 'vendedor1' AND r.code = 'VENDEDOR');

-- Turno de caja abierto por defecto para pruebas inmediatas
INSERT INTO cash_sessions (cash_register_id, user_id, opening_balance, status)
VALUES (1, 1, 100.00, 'OPEN');

-- 3. Catalogo Farmaceutico: Laboratorios, Principios Activos y Acciones Terapeuticas
INSERT INTO laboratories (code, name, short_name) VALUES
  ('MEDIFARMA', 'MEDIFARMA S.A.', 'MEDIFARMA'),
  ('PORTUGAL', 'LABORATORIOS PORTUGAL S.R.L.', 'PORTUGAL'),
  ('GENFAR', 'GENFAR PERU S.A.', 'GENFAR'),
  ('FARMINDUSTRIA', 'FARMINDUSTRIA S.A.', 'FARMINDUST'),
  ('HERSIL', 'HERSIL S.A. LABORATORIOS', 'HERSIL');

INSERT INTO active_ingredients (name, description) VALUES
  ('PARACETAMOL', 'Analgesico y antipiretico'),
  ('AMOXICILINA', 'Antibiotico betalactamico'),
  ('ACIDO CLAVULANICO', 'Inhibidor de betalactamasas'),
  ('IBUPROFENO', 'Antiinflamatorio no esteroideo (AINE)'),
  ('LOSARTAN POTASICO', 'Antihipertensivo ARA-II'),
  ('CLONAZEPAM', 'Benzodiacepina - Psicotropico sujeto a fiscalizacion'),
  ('CETIRIZINA', 'Antihistaminico H1');

INSERT INTO therapeutic_actions (name, description) VALUES
  ('ANALGESICO / ANTIPIRETICO', 'Alivio del dolor y la fiebre'),
  ('ANTIBIOTICO', 'Infecciones bacterianas'),
  ('ANTIINFLAMATORIO (AINE)', 'Dolor e inflamacion'),
  ('ANTIHIPERTENSIVO', 'Control de presion arterial'),
  ('ANSIOLITICO / PSICOTROPICO', 'Sistema nervioso central'),
  ('ANTIALERGICO', 'Rinitis y alergias');

-- 4. Proveedores y Medicos (CMP)
INSERT INTO suppliers (ruc, business_name, contact_name, phone, payment_terms_days) VALUES
  ('20100018625', 'DROGUERIA ALFARO S.A.C.', 'Carlos Gomez', '01-4445566', 30),
  ('20100123456', 'QUIMICA SUIZA S.A.C.', 'Maria Torres', '01-2114000', 45);

INSERT INTO doctors (cmp_number, full_name, specialty) VALUES
  ('045821', 'DR. RICARDO PALMA SORIANO', 'Medicina Interna'),
  ('062190', 'DRA. ELENA VARGAS LLOSA', 'Psiquiatria');

-- 5. Productos de ejemplo (Fraccionables, Compuestos y Psicotropico)
-- Producto 1: Panadol Forte / Paracetamol 500mg Caja x 100 Tab
INSERT INTO products (
  sku, name, laboratory_id, therapeutic_action_id, pharmaceutical_form_id,
  base_unit_id, allow_fraction, tax_type_code, max_discount_pct, incentive_per_pack,
  min_stock, shelf_location, sanitary_registration, is_psychotropic, requires_prescription
) VALUES
  ('PROD-0001', 'PARACETAMOL 500MG PORTUGAL CAJA X 100 TAB', 2, 1, 1, 1, TRUE, 'GRAVADO', 10.00, 1.50, 50, 'ANAQUEL A-01', 'EN-01234', FALSE, FALSE),
  ('PROD-0002', 'DOLOCORDALAN / PARACETAMOL 500MG MEDIFARMA CAJA X 100 TAB', 1, 1, 1, 1, TRUE, 'GRAVADO', 10.00, 2.00, 40, 'ANAQUEL A-02', 'EE-04512', FALSE, FALSE),
  ('PROD-0003', 'AMOXICILINA 500MG + AC. CLAVULANICO 125MG CAJA X 14 TAB', 3, 2, 1, 1, TRUE, 'GRAVADO', 5.00, 3.00, 28, 'ANAQUEL B-01', 'EE-09811', FALSE, TRUE),
  ('PROD-0004', 'IBUPROFENO 400MG SUSPENSION ORAL FRASCO X 120ML', 4, 3, 3, 4, FALSE, 'GRAVADO', 5.00, 1.00, 10, 'ANAQUEL C-03', 'EN-05521', FALSE, FALSE),
  ('PROD-0005', 'CLONAZEPAM 2MG CAJA X 30 TAB (PSICOTROPICO)', 5, 5, 1, 1, TRUE, 'GRAVADO', 0.00, 0.00, 30, 'GAVETA LLAVE-01', 'EN-07799', TRUE, TRUE);

-- Principios activos por producto (incluyendo compuesto Amoxicilina + Ac. Clavulanico y sustituto Paracetamol)
INSERT INTO product_active_ingredients (product_id, active_ingredient_id, concentration) VALUES
  (1, 1, '500 mg'),
  (2, 1, '500 mg'),
  (3, 2, '500 mg'),
  (3, 3, '125 mg'),
  (4, 4, '400 mg / 5 mL'),
  (5, 6, '2 mg');

-- Presentaciones (Unidad, Blister, Caja)
INSERT INTO product_presentations (product_id, unit_id, factor_base, price_incl_igv, is_default_sale) VALUES
  -- PROD-0001: Paracetamol Portugal (Und S/ 0.30, Blister x 10 S/ 2.50, Caja x 100 S/ 20.00)
  (1, 1, 1,   0.30, FALSE),
  (1, 2, 10,  2.50, TRUE),
  (1, 3, 100, 20.00, FALSE),
  -- PROD-0002: Paracetamol Medifarma (Und S/ 0.50, Blister x 10 S/ 4.50, Caja x 100 S/ 40.00)
  (2, 1, 1,   0.50, FALSE),
  (2, 2, 10,  4.50, TRUE),
  (2, 3, 100, 40.00, FALSE),
  -- PROD-0003: Amoxicilina + Ac. Clavulanico (Und S/ 2.50, Caja x 14 S/ 32.00)
  (3, 1, 1,   2.50, FALSE),
  (3, 3, 14,  32.00, TRUE),
  -- PROD-0004: Ibuprofeno Jarabe (Frasco x 1 S/ 12.50)
  (4, 4, 1,   12.50, TRUE),
  -- PROD-0005: Clonazepam 2mg (Und S/ 1.20, Caja x 30 S/ 30.00)
  (5, 1, 1,   1.20, FALSE),
  (5, 3, 30,  30.00, TRUE);

-- Codigos de barras por presentacion
INSERT INTO product_barcodes (presentation_id, barcode) VALUES
  (2, '7750001000012'), -- Paracetamol Portugal Blister
  (3, '7750001000019'), -- Paracetamol Portugal Caja
  (5, '7750002000012'), -- Paracetamol Medifarma Blister
  (8, '7750003000014'), -- Amoxicilina Caja x 14
  (9, '7750004000011'), -- Ibuprofeno Frasco
  (11, '7750005000018'); -- Clonazepam Caja x 30

-- 6. Lotes (FEFO con varios lotes por producto y distintas fechas de vencimiento)
INSERT INTO lots (product_id, lot_code, expiration_date, is_auto_generated) VALUES
  -- Paracetamol Portugal: 2 lotes para probar consumo multi-lote FEFO
  (1, 'L2026-01', CURRENT_DATE + INTERVAL '25 days', FALSE),  -- Proximo a vencer (Semaforo Naranja)
  (1, 'L2027-08', CURRENT_DATE + INTERVAL '420 days', FALSE), -- Verde
  -- Paracetamol Medifarma
  (2, 'MF-9912',  CURRENT_DATE + INTERVAL '300 days', FALSE),
  -- Amoxicilina + Clavulanico
  (3, 'GF-4401',  CURRENT_DATE + INTERVAL '75 days', FALSE),  -- Semaforo Amarillo
  -- Ibuprofeno Jarabe
  (4, 'SL-301127', CURRENT_DATE + INTERVAL '365 days', TRUE),
  -- Clonazepam
  (5, 'HER-881',  CURRENT_DATE + INTERVAL '500 days', FALSE);

-- Existencias por lote en Almacen Mostrador (warehouse_id = 1)
INSERT INTO lot_stock (warehouse_id, lot_id, stock_initial, stock_base, entry_date, unit_cost_entry, status) VALUES
  (1, 1, 100, 15,  CURRENT_DATE - INTERVAL '60 days', 0.1200, 'ACTIVE'), -- Quedan 15 tab del lote que vence pronto
  (1, 2, 200, 200, CURRENT_DATE - INTERVAL '10 days', 0.1300, 'ACTIVE'), -- 200 tab del lote nuevo
  (1, 3, 100, 100, CURRENT_DATE - INTERVAL '15 days', 0.2500, 'ACTIVE'),
  (1, 4, 56,  42,  CURRENT_DATE - INTERVAL '20 days', 1.4000, 'ACTIVE'),
  (1, 5, 20,  18,  CURRENT_DATE - INTERVAL '30 days', 6.5000, 'ACTIVE'),
  (1, 6, 60,  60,  CURRENT_DATE - INTERVAL '5 days',  0.5000, 'ACTIVE');

-- Saldos consolidados por producto y almacen
INSERT INTO stock_balances (warehouse_id, product_id, stock_base, avg_cost, last_cost) VALUES
  (1, 1, 215, 0.1293, 0.1300),
  (1, 2, 100, 0.2500, 0.2500),
  (1, 3, 42,  1.4000, 1.4000),
  (1, 4, 18,  6.5000, 6.5000),
  (1, 5, 60,  0.5000, 0.5000);

-- Movimientos iniciales en el Kardex inmutable (OPENING)
INSERT INTO inventory_movements (
  warehouse_id, product_id, lot_id, movement_type, direction,
  quantity_base, unit_cost, lot_balance_after, product_balance_after,
  reference_table, reference_id, document_number, created_by
) VALUES
  (1, 1, 1, 'OPENING', 1, 15,  0.1200, 15,  15,  'stock_adjustments', 1, 'INV-INI-0001', 1),
  (1, 1, 2, 'OPENING', 1, 200, 0.1300, 200, 215, 'stock_adjustments', 1, 'INV-INI-0001', 1),
  (1, 2, 3, 'OPENING', 1, 100, 0.2500, 100, 100, 'stock_adjustments', 1, 'INV-INI-0001', 1),
  (1, 3, 4, 'OPENING', 1, 42,  1.4000, 42,  42,  'stock_adjustments', 1, 'INV-INI-0001', 1),
  (1, 4, 5, 'OPENING', 1, 18,  6.5000, 18,  18,  'stock_adjustments', 1, 'INV-INI-0001', 1),
  (1, 5, 6, 'OPENING', 1, 60,  0.5000, 60,  60,  'stock_adjustments', 1, 'INV-INI-0001', 1);
