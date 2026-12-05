<#
.SYNOPSIS
  Backup automatizado de PostgreSQL para SOSFAR ERP (formato custom comprimido + SHA-256 + retención).
.EXAMPLE
  .\backup_postgres.ps1 -DbHost localhost -DbPort 5434 -DbName farmacia_erp -DbUser postgres -BackupDir "D:\Backups\SOSFAR" -RetentionDays 14
#>
param(
  [string]$DbHost = $env:DB_HOST ?? "localhost",
  [string]$DbPort = $env:DB_PORT ?? "5433",
  [string]$DbName = $env:DB_NAME ?? "farmacia_erp",
  [string]$DbUser = $env:DB_USER ?? "postgres",
  [string]$BackupDir = $env:BACKUP_DIR ?? "D:\Backups\SOSFAR",
  [int]$RetentionDays = 14
)

$ErrorActionPreference = "Stop"
if (!(Test-Path $BackupDir)) {
  New-Item -ItemType Directory -Path $BackupDir -Force | Out-Null
}

$Timestamp = Get-Date -Format "yyyyMMdd_HHmmss"
$DumpFile = Join-Path $BackupDir "${DbName}_${Timestamp}.dump"
$ShaFile = "${DumpFile}.sha256"

Write-Host "[SOSFAR Backup] Iniciando pg_dump de $DbName ($DbHost`:$DbPort)..."
& pg_dump -h $DbHost -p $DbPort -U $DbUser -F c -Z 9 -f $DumpFile $DbName
if ($LASTEXITCODE -ne 0) {
  throw "pg_dump falló con código de salida $LASTEXITCODE"
}

$Hash = (Get-FileHash -Path $DumpFile -Algorithm SHA256).Hash
"$Hash  $(Split-Path $DumpFile -Leaf)" | Out-File -FilePath $ShaFile -Encoding utf8

Write-Host "[SOSFAR Backup] Generado: $DumpFile (SHA-256: $Hash)"

$Cutoff = (Get-Date).AddDays(-$RetentionDays)
Get-ChildItem -Path $BackupDir -Include *.dump,*.sha256 -File | Where-Object { $_.LastWriteTime -lt $Cutoff } | ForEach-Object {
  Remove-Item $_.FullName -Force
  Write-Host "[SOSFAR Backup] Eliminado respaldo expirado: $($_.Name)"
}
