-- =====================================================================
-- V5: Serie FC01 para Notas de Credito de Facturas (SUNAT)
-- =====================================================================

INSERT INTO document_series (branch_id, cash_register_id, doc_type, series, current_number)
VALUES (1, 1, 'NOTA_CREDITO', 'FC01', 0)
ON CONFLICT (branch_id, doc_type, series) DO NOTHING;
