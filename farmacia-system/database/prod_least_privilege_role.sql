-- ============================================================================
-- SOSFAR ERP - Configuracion de Roles PostgreSQL con Minimo Privilegio (Prod)
-- ============================================================================
-- Ejecutar como superusuario (postgres) una sola vez antes del despliegue:
--   1. sosfar_migrator: propietario / DDL exclusivo para Flyway.
--   2. sosfar_app:      usuario runtime para Spring Boot (sin DDL, ni DELETE/UPDATE
--                       en libros mayores inmutables inventory_movements / audit_log).
-- Reemplazar las contraseñas antes de ejecutar en produccion.
-- ============================================================================

DO $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'sosfar_migrator') THEN
    CREATE ROLE sosfar_migrator WITH LOGIN PASSWORD 'CAMBIAR_MIGRATOR_SECRET_2026!';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'sosfar_app') THEN
    CREATE ROLE sosfar_app WITH LOGIN PASSWORD 'CAMBIAR_APP_RUNTIME_SECRET_2026!';
  END IF;
END
$$;

-- Asignar esquema public al rol migrador
ALTER SCHEMA public OWNER TO sosfar_migrator;
GRANT ALL PRIVILEGES ON DATABASE farmacia_erp TO sosfar_migrator;

-- Privilegios base minimos para sosfar_app
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
GRANT CONNECT ON DATABASE farmacia_erp TO sosfar_app;
GRANT USAGE ON SCHEMA public TO sosfar_app;

-- Por defecto, tablas y secuencias operativas solo CRUD controlado (sin TRUNCATE ni REFERENCES DDL)
GRANT SELECT, INSERT, UPDATE ON ALL TABLES IN SCHEMA public TO sosfar_app;
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO sosfar_app;

-- Excepciones necesarias de DELETE controlado en tablas puente de asignacion/preferencia
GRANT DELETE ON TABLE user_roles TO sosfar_app;

-- Inmutabilidad reforzada a nivel de privilegios DB en libros mayores y migraciones
REVOKE UPDATE, DELETE, TRUNCATE ON TABLE inventory_movements FROM sosfar_app;
REVOKE UPDATE, DELETE, TRUNCATE ON TABLE audit_log FROM sosfar_app;
REVOKE INSERT, UPDATE, DELETE, TRUNCATE ON TABLE flyway_schema_history FROM sosfar_app;

-- Asegurar privilegios futuros cuando sosfar_migrator cree nuevas tablas via Flyway
ALTER DEFAULT PRIVILEGES FOR ROLE sosfar_migrator IN SCHEMA public
  GRANT SELECT, INSERT, UPDATE ON TABLES TO sosfar_app;
ALTER DEFAULT PRIVILEGES FOR ROLE sosfar_migrator IN SCHEMA public
  GRANT USAGE, SELECT ON SEQUENCES TO sosfar_app;
