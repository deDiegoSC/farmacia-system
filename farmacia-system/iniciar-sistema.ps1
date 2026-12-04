param(
    [string]$DbPassword = $env:DB_PASSWORD,
    [int]$DbPort = 5433,
    [string]$DbUser = "postgres"
)

if (-not $DbPassword) {
    $DbPassword = Read-Host "Ingresa la contrasena de PostgreSQL para el usuario '$DbUser' (puerto $DbPort)"
}

$env:PGPASSWORD = $DbPassword
$env:DB_PASSWORD = $DbPassword
$env:DB_USER = $DbUser
$env:DB_URL = "jdbc:postgresql://localhost:$DbPort/farmacia_erp"

$psqlPath = "C:\Program Files\PostgreSQL\14\bin\psql.exe"
if (-not (Test-Path $psqlPath)) {
    $psqlPath = "D:\PostgreSQL\18\bin\psql.exe"
}

Write-Host "1. Verificando base de datos 'farmacia_erp' en localhost:$DbPort..." -ForegroundColor Cyan
$exists = & $psqlPath -h localhost -p $DbPort -U $DbUser -tAc "SELECT 1 FROM pg_database WHERE datname = 'farmacia_erp'"
if ($LASTEXITCODE -ne 0) {
    Write-Host "Error de autenticacion con PostgreSQL en el puerto $DbPort. Verifica usuario/contrasena." -ForegroundColor Red
    exit 1
}

if ($exists -ne "1") {
    & $psqlPath -h localhost -p $DbPort -U $DbUser -c "CREATE DATABASE farmacia_erp ENCODING 'UTF8';"
    Write-Host "Base de datos 'farmacia_erp' creada con exito." -ForegroundColor Green
} else {
    Write-Host "Base de datos 'farmacia_erp' lista." -ForegroundColor Green
}

$mvnCmd = "C:\Users\DIEGO\.m2\wrapper\dists\apache-maven-3.9.9\977a63e90f436cd6ade95b4c0e10c20c\bin\mvn.cmd"

Write-Host "2. Iniciando Backend Spring Boot 3 (Java 21) en http://localhost:8080 (Flyway aplicara V1 y V2 automaticamente)..." -ForegroundColor Cyan
Start-Process powershell -ArgumentList "-NoExit", "-Command", "`$env:DB_URL='$env:DB_URL'; `$env:DB_USER='$DbUser'; `$env:DB_PASSWORD='$DbPassword'; Set-Location 'd:\Antigravity projects\DIEGOGO\farmacia-system\backend'; & '$mvnCmd' spring-boot:run"

Write-Host "3. Iniciando Frontend React + TypeScript (POS & Almacen) en http://localhost:5173 ..." -ForegroundColor Cyan
Start-Process powershell -ArgumentList "-NoExit", "-Command", "Set-Location 'd:\Antigravity projects\DIEGOGO\farmacia-system\frontend'; npm run dev"
