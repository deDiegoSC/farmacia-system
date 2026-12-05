-- =====================================================================
-- V7: Persistencia inmutable de evidencia XML UBL 2.1 y CDR SUNAT/OSE
-- =====================================================================
ALTER TABLE sunat_submissions
  ADD COLUMN IF NOT EXISTS xml_content TEXT,
  ADD COLUMN IF NOT EXISTS cdr_content TEXT;
