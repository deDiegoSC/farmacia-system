#!/usr/bin/env bash
set -euo pipefail

# Backup automatizado PostgreSQL SOSFAR ERP (pg_dump formato custom + SHA-256 + retencion)
DB_HOST="${DB_HOST:-db}"
DB_PORT="${DB_PORT:-5432}"
DB_NAME="${DB_NAME:-farmacia_erp}"
DB_USER="${DB_USER:-postgres}"
BACKUP_DIR="${BACKUP_DIR:-/backups}"
RETENTION_DAYS="${RETENTION_DAYS:-14}"

mkdir -p "$BACKUP_DIR"
TS="$(date +%Y%m%d_%H%M%S)"
DUMP_FILE="${BACKUP_DIR}/${DB_NAME}_${TS}.dump"

echo "[SOSFAR Backup] Ejecutando pg_dump sobre ${DB_NAME}@${DB_HOST}:${DB_PORT}..."
pg_dump -h "$DB_HOST" -p "$DB_PORT" -U "$DB_USER" -F c -Z 9 -f "$DUMP_FILE" "$DB_NAME"
sha256sum "$DUMP_FILE" > "${DUMP_FILE}.sha256"

echo "[SOSFAR Backup] Archivo creado: ${DUMP_FILE}"
find "$BACKUP_DIR" -type f \( -name "*.dump" -o -name "*.sha256" \) -mtime +"$RETENTION_DAYS" -delete
