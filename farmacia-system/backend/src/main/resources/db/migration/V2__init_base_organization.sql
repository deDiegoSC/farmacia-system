-- =====================================================================
-- V2: Estructura organizacional base de produccion (sin usuarios ni datos demo)
-- =====================================================================
-- Los usuarios, productos de ejemplo y saldos iniciales de prueba se cargan
-- unicamente en perfiles 'dev' y 'test' desde classpath:db/seed.

INSERT INTO branches (code, name, ruc, address, ubigeo, phone, sunat_establishment_code)
VALUES ('001', 'SEDE PRINCIPAL', '00000000000', 'DIRECCION POR CONFIGURAR', '150101', '', '0000')
ON CONFLICT (code) DO NOTHING;

INSERT INTO warehouses (branch_id, code, name, is_default_pos)
VALUES
  (1, 'ALM-POS', 'Almacen Mostrador (Ventas POS)', TRUE),
  (1, 'ALM-CEN', 'Almacen Principal (Trastienda)', FALSE)
ON CONFLICT (branch_id, code) DO NOTHING;

INSERT INTO cash_registers (branch_id, code, name, printer_name)
VALUES (1, 'CAJA-01', 'Caja Principal 01', 'TERMICA_80MM')
ON CONFLICT (branch_id, code) DO NOTHING;

INSERT INTO document_series (branch_id, cash_register_id, doc_type, series, current_number)
VALUES
  (1, 1, 'BOLETA', 'B001', 0),
  (1, 1, 'FACTURA', 'F001', 0),
  (1, 1, 'NOTA_VENTA', 'NV01', 0),
  (1, 1, 'NOTA_CREDITO', 'BC01', 0)
ON CONFLICT (branch_id, doc_type, series) DO NOTHING;
