#!/bin/sh
set -eu

if [ -z "${DB_MIGRATOR_PASSWORD:-}" ] || [ -z "${DB_APP_PASSWORD:-}" ]; then
  echo "ERROR: DB_MIGRATOR_PASSWORD y DB_APP_PASSWORD son obligatorias." >&2
  exit 1
fi

psql -v ON_ERROR_STOP=1 \
  --username "$POSTGRES_USER" \
  --dbname "$POSTGRES_DB" \
  -v db_name="$POSTGRES_DB" \
  -v migrator_user="${DB_MIGRATOR_USER:-sosfar_migrator}" \
  -v migrator_password="$DB_MIGRATOR_PASSWORD" \
  -v app_user="${DB_APP_USER:-sosfar_app}" \
  -v app_password="$DB_APP_PASSWORD" \
  -f /opt/sosfar/prod_least_privilege_role.sql
