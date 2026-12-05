-- ============================================================================
-- SOSFAR ERP - Configuracion de Roles PostgreSQL con Minimo Privilegio (Prod)
-- ============================================================================
-- Sin contraseñas quemadas. Ejecutar con psql pasando las variables secretas:
--   psql -h <host> -p <port> -U postgres -d farmacia_erp -v ON_ERROR_STOP=1 \
--        -v db_name=farmacia_erp \
--        -v migrator_user=sosfar_migrator -v migrator_password="<SECRET_MIN_16>" \
--        -v app_user=sosfar_app -v app_password="<SECRET_MIN_16>" \
--        -f database/prod_least_privilege_role.sql
-- ============================================================================

SELECT set_config('sosfar.db_name',       :'db_name',           false);
SELECT set_config('sosfar.mig_user',      :'migrator_user',     false);
SELECT set_config('sosfar.mig_password',  :'migrator_password', false);
SELECT set_config('sosfar.app_user',      :'app_user',          false);
SELECT set_config('sosfar.app_password',  :'app_password',      false);

DO $$
DECLARE
  v_db       TEXT := NULLIF(trim(current_setting('sosfar.db_name', true)), '');
  v_mig_user TEXT := NULLIF(trim(current_setting('sosfar.mig_user', true)), '');
  v_mig_pwd  TEXT := NULLIF(trim(current_setting('sosfar.mig_password', true)), '');
  v_app_user TEXT := NULLIF(trim(current_setting('sosfar.app_user', true)), '');
  v_app_pwd  TEXT := NULLIF(trim(current_setting('sosfar.app_password', true)), '');
BEGIN
  IF v_db IS NULL OR v_mig_user IS NULL OR v_app_user IS NULL THEN
    RAISE EXCEPTION 'Debe especificar db_name, migrator_user y app_user.';
  END IF;
  IF v_mig_pwd IS NULL OR length(v_mig_pwd) < 16 THEN
    RAISE EXCEPTION 'migrator_password debe definirse y tener al menos 16 caracteres.';
  END IF;
  IF v_app_pwd IS NULL OR length(v_app_pwd) < 16 THEN
    RAISE EXCEPTION 'app_password debe definirse y tener al menos 16 caracteres.';
  END IF;

  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = v_mig_user) THEN
    EXECUTE format('CREATE ROLE %I WITH LOGIN PASSWORD %L', v_mig_user, v_mig_pwd);
  ELSE
    EXECUTE format('ALTER ROLE %I WITH LOGIN PASSWORD %L', v_mig_user, v_mig_pwd);
  END IF;

  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = v_app_user) THEN
    EXECUTE format('CREATE ROLE %I WITH LOGIN PASSWORD %L', v_app_user, v_app_pwd);
  ELSE
    EXECUTE format('ALTER ROLE %I WITH LOGIN PASSWORD %L', v_app_user, v_app_pwd);
  END IF;

  EXECUTE format('ALTER SCHEMA public OWNER TO %I', v_mig_user);
  EXECUTE format('GRANT ALL PRIVILEGES ON DATABASE %I TO %I', v_db, v_mig_user);

  EXECUTE 'REVOKE CREATE ON SCHEMA public FROM PUBLIC';
  EXECUTE format('GRANT CONNECT ON DATABASE %I TO %I', v_db, v_app_user);
  EXECUTE format('GRANT USAGE ON SCHEMA public TO %I', v_app_user);

  -- Si las tablas ya existen (post-Flyway), aplicar permisos exactos de inmediato
  EXECUTE format('GRANT SELECT, INSERT, UPDATE ON ALL TABLES IN SCHEMA public TO %I', v_app_user);
  EXECUTE format('GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO %I', v_app_user);

  IF to_regclass('public.user_roles') IS NOT NULL THEN
    EXECUTE format('GRANT DELETE ON TABLE user_roles TO %I', v_app_user);
  END IF;
  IF to_regclass('public.inventory_movements') IS NOT NULL THEN
    EXECUTE format('REVOKE UPDATE, DELETE, TRUNCATE ON TABLE inventory_movements FROM %I', v_app_user);
  END IF;
  IF to_regclass('public.audit_log') IS NOT NULL THEN
    EXECUTE format('REVOKE UPDATE, DELETE, TRUNCATE ON TABLE audit_log FROM %I', v_app_user);
  END IF;
  IF to_regclass('public.flyway_schema_history') IS NOT NULL THEN
    EXECUTE format('REVOKE INSERT, UPDATE, DELETE, TRUNCATE ON TABLE flyway_schema_history FROM %I', v_app_user);
  END IF;

  -- Privilegios por defecto para futuras migraciones creadas por sosfar_migrator
  EXECUTE format(
    'ALTER DEFAULT PRIVILEGES FOR ROLE %I IN SCHEMA public GRANT SELECT, INSERT, UPDATE ON TABLES TO %I',
    v_mig_user, v_app_user
  );
  EXECUTE format(
    'ALTER DEFAULT PRIVILEGES FOR ROLE %I IN SCHEMA public GRANT USAGE, SELECT ON SEQUENCES TO %I',
    v_mig_user, v_app_user
  );
END
$$;
