-- =====================================================================
-- V9: Refuerzo idempotente de privilegios minimos para el rol runtime sosfar_app
-- =====================================================================
-- Cuando las migraciones se ejecutan como sosfar_migrator (o postgres),
-- asegura que el usuario runtime sosfar_app reciba CRUD operativo sobre las
-- tablas creadas por Flyway y mantenga bloqueado UPDATE/DELETE/TRUNCATE
-- en libros mayores inmutables y flyway_schema_history.

DO $$
BEGIN
  IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'sosfar_app') THEN
    EXECUTE 'GRANT USAGE ON SCHEMA public TO sosfar_app';
    EXECUTE 'GRANT SELECT, INSERT, UPDATE ON ALL TABLES IN SCHEMA public TO sosfar_app';
    EXECUTE 'GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO sosfar_app';
    IF to_regclass('public.user_roles') IS NOT NULL THEN
      EXECUTE 'GRANT DELETE ON TABLE user_roles TO sosfar_app';
    END IF;
    IF to_regclass('public.inventory_movements') IS NOT NULL THEN
      EXECUTE 'REVOKE UPDATE, DELETE, TRUNCATE ON TABLE inventory_movements FROM sosfar_app';
    END IF;
    IF to_regclass('public.audit_log') IS NOT NULL THEN
      EXECUTE 'REVOKE UPDATE, DELETE, TRUNCATE ON TABLE audit_log FROM sosfar_app';
    END IF;
    IF to_regclass('public.flyway_schema_history') IS NOT NULL THEN
      EXECUTE 'REVOKE INSERT, UPDATE, DELETE, TRUNCATE ON TABLE flyway_schema_history FROM sosfar_app';
    END IF;
  END IF;
END
$$;
