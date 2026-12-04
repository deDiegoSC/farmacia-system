-- =====================================================================
-- V6: Preferencias de interfaz (tema, color, imagen de fondo, modo noche)
--     aisladas por usuario en PostgreSQL
-- =====================================================================

ALTER TABLE users
  ADD COLUMN IF NOT EXISTS ui_preferences JSONB;
