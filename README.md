# SOSFAR — Sistema Moderno de Gestión Farmacéutica (POS + Almacén FEFO + Kardex + SUNAT)

Plataforma ERP farmacéutica construida con **Java 21 + Spring Boot 3.4 + Flyway + PostgreSQL 16** y **React 18 + TypeScript + Vite + Tailwind CSS**, con interfaz MDI, motor FEFO concurrente con bloqueo pesimista, Kardex inmutable por triggers SQL, COSP ponderado, CxC/CxP, libro DIGEMID de psicotrópicos y facturación electrónica SUNAT UBL 2.1.

---

## Estructura del Repositorio

```text
.
├── farmacia-system/
│   ├── backend/                  # API REST Java 21 / Spring Boot 3.4 + Flyway
│   ├── frontend/                 # SPA React 18 / TypeScript / Vite (MDI + Offline Queue)
│   ├── database/                 # Scripts SQL/shell de mínimo privilegio (sosfar_migrator / sosfar_app)
│   ├── scripts/                  # Respaldos automatizados pg_dump (.ps1 / .sh)
│   ├── docker-compose.yml        # Entorno local de desarrollo (PostgreSQL 16)
│   ├── docker-compose.prod.yml   # Entorno de producción endurecido (PostgreSQL 16 + rol sosfar_app)
│   └── .env.example              # Plantilla de variables de entorno obligatorias
├── docs/                         # Documentación de implementación y Manual de Usuario (.docx)
├── legacy/                       # Código y hojas de análisis heredados del sistema VB6 original
├── render.yaml                   # Blueprint de despliegue en producción (perfil prod, PostgreSQL 16)
└── .github/workflows/            # CI de pruebas (Java 21 + Postgres 16), npm audit y OWASP
```

---

## Requisitos Previos

- **Java 21 (JDK)** y **Maven 3.9+** (o usar el wrapper configurado)
- **PostgreSQL 16** (o Docker + Docker Compose)
- **Node.js 20+** y **npm**

---

## Variables de Entorno Obligatorias

La aplicación **no contiene contraseñas ni llaves JWT por defecto**: en `prod` fallará al iniciar si falta cualquier secreto.

| Variable | Perfil | Descripción |
| --- | --- | --- |
| `SPRING_PROFILES_ACTIVE` | Todos | `prod` en producción (valor por defecto), `dev` en desarrollo local |
| `DB_URL` / `DB_HOST`, `DB_PORT`, `DB_NAME` | Todos | Conexión a PostgreSQL 16 |
| `DB_USER` / `DB_PASSWORD` | `dev`, `prod` | En `prod` usar el rol de mínimo privilegio **`sosfar_app`** (sin DDL ni `UPDATE`/`DELETE` en Kardex/Auditoría) |
| `DB_MIGRATOR_USER` / `DB_MIGRATOR_PASSWORD` | `prod` | Rol **`sosfar_migrator`** exclusivo para ejecutar migraciones Flyway (`V1`–`V9`) |
| `JWT_SECRET` | Todos | Secreto HS256 de al menos **32 bytes** (generar con `openssl rand -base64 48`) |
| `APP_CRYPTO_KEY` | `prod` | Llave maestra AES-256-GCM (**>= 32 bytes**, distinta de `JWT_SECRET`) para credenciales SOL y certificados `.p12` |
| `CORS_ALLOWED_ORIGINS` | `prod` | Orígenes HTTPS permitidos separados por coma (ej. `https://sosfar.tu-farmacia.pe`) |
| `BOOTSTRAP_ADMIN_USERNAME` | Opcional | Usuario inicial si la tabla `users` está vacía (por defecto `admin`) |
| `BOOTSTRAP_ADMIN_PASSWORD` | Solo 1er arranque | Contraseña inicial (`>= 12` caracteres en `prod`). Se hashea con Argon2id solo si hay `0` usuarios y puede retirarse luego |
| `BOOTSTRAP_ADMIN_PIN` | Opcional | PIN inicial de supervisor Q.F. (solo en el primer arranque cuando hay `0` usuarios) |
| `PERU_API_PROVIDER` / `PERU_API_TOKEN` | Opcional | Token para consulta automática RENIEC/SUNAT (`apis_net_pe` o `decolecta`) al crear usuarios, proveedores o clientes |
| `TEST_DB_PASSWORD` | `test` | Contraseña de PostgreSQL de pruebas (puerto `5433`, BD `farmacia_erp_test`) |
| `TEST_JWT_SECRET` | `test` | Secreto JWT (`>= 32` bytes) usado al ejecutar `mvn test` |

Copia la plantilla de ejemplo antes de levantar con Docker:

```bash
cp farmacia-system/.env.example farmacia-system/.env
```

---

## Cómo Levantar en Desarrollo Local (`dev`)

> **Nota sobre migraciones:** las migraciones de producción (`classpath:db/migration`) solo crean la estructura organizacional base (`branches`, `warehouses`, `cash_registers`, `document_series`, roles y permisos). Los usuarios y catálogo demo (`admin`, `qf`, `cajero1`, `vendedor1`, `almacen1`) viven únicamente en `classpath:db/seed` (`V2_1__seed_demo_data.sql`) y **solo se ejecutan en perfiles `dev` y `test`**.

1. **Con Docker Compose (`dev`):**
   ```bash
   cd farmacia-system
   # Definir DB_PASSWORD y JWT_SECRET en .env (SPRING_PROFILES_ACTIVE=dev)
   docker compose up -d --build
   ```

2. **Manual (Backend + Frontend Vite):**
   ```powershell
   # Backend (PowerShell)
   cd farmacia-system\backend
   $env:SPRING_PROFILES_ACTIVE="dev"
   $env:DB_PASSWORD="<TU_CLAVE_LOCAL>"
   $env:JWT_SECRET="<SECRETO_LOCAL_MIN_32_BYTES>"
   mvn spring-boot:run
   ```
   ```bash
   # Frontend
   cd farmacia-system/frontend
   npm install
   npm run dev
   ```

*(Si una base local antigua de desarrollo ya tenía aplicada la vieja migración `V2__seed_demo_data.sql`, recrea esa BD local de desarrollo antes de arrancar para aplicar la nueva separación limpia `V2` + `V2_1`).*

---

## Despliegue en Producción (`prod`) y Rol de Mínimo Privilegio

1. **Aprovisionar roles `sosfar_migrator` y `sosfar_app` en PostgreSQL 16:**
   ```bash
   psql -h <HOST> -p 5432 -U postgres -d farmacia_erp -v ON_ERROR_STOP=1 \
     -v db_name=farmacia_erp \
     -v migrator_user=sosfar_migrator -v migrator_password="<CLAVE_MIGRATOR_16+>" \
     -v app_user=sosfar_app -v app_password="<CLAVE_APP_16+>" \
     -f farmacia-system/database/prod_least_privilege_role.sql
   ```
   O automáticamente con `docker-compose.prod.yml`:
   ```bash
   cd farmacia-system
   docker compose -f docker-compose.prod.yml --env-file .env up -d --build
   ```
2. **Primer usuario Administrador en producción:**
   - Define `BOOTSTRAP_ADMIN_PASSWORD` (y opcionalmente `BOOTSTRAP_ADMIN_PIN`) solo para el primer arranque cuando la tabla `users` esté vacía.
   - Una vez creado el administrador con Argon2id, retira `BOOTSTRAP_ADMIN_PASSWORD` de las variables de entorno.
   - Swagger/OpenAPI (`/swagger-ui.html`, `/v3/api-docs`) y `/api/auth/demo-accounts` permanecen deshabilitados en `prod`.

---

## Ejecución de Pruebas y Auditoría de Vulnerabilidades

### Backend (Integración PostgreSQL + FEFO + Seguridad + ArchUnit)
Requiere PostgreSQL en el puerto `5433` con la base `farmacia_erp_test`:

```powershell
cd farmacia-system\backend
$env:TEST_DB_PASSWORD="<TU_PASSWORD_POSTGRES_TEST>"
$env:TEST_JWT_SECRET="TestJwtSecretKeyConMasDe32BytesDeLongitud2026!"
mvn test
```

### Frontend (Vitest + TypeScript + Vite Build)

```bash
cd farmacia-system/frontend
npm test
npm run build
```

### Auditoría de Dependencias
- **Frontend:**
  ```bash
  cd farmacia-system/frontend
  npm run audit       # Dependencias de producción (--omit=dev --audit-level=high)
  npm run audit:all   # Incluye devDependencies (vite/esbuild)
  ```
- **Backend (OWASP Dependency-Check, CVSS >= 7):**
  ```bash
  cd farmacia-system/backend
  mvn org.owasp:dependency-check-maven:check -Psecurity-audit
  ```
  *(Opcional: definir `NVD_API_KEY` para acelerar la descarga de la base NVD).*
