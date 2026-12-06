# Contexto del Sistema: SOSFAR Pharmacy ERP (`farmacia-system`)

> Documento autocontenido para retomar el trabajo del sistema **SOSFAR** en un chat nuevo sin perder contexto técnico ni operativo.

---

## 1. Datos generales y reglas de trabajo
- **Carpeta del proyecto:** `d:\Antigravity projects\DIEGOGO\farmacia-system` (`README.md` y `render.yaml` en `d:\Antigravity projects\DIEGOGO\`)
- **Repositorio GitHub:** `https://github.com/deDiegoSC/farmacia-system`
- **Rama activa:** `main` (último commit local: `61ff2ba`)
- **Skills instaladas en el proyecto:**
  - Backend: `.agent/skills/backend-farmacia/SKILL.md`
  - UI/UX: `.agents/skills/ui-ux-pro-max/SKILL.md`
- **Reglas del usuario:**
  - Responder siempre en **español**.
  - **Nunca ejecutar `git push` automáticamente:** crear commits locales limpios y dejar el `git push origin main` al usuario.
  - **Shell local:** Windows + PowerShell 5.1 (usar `;`, no `&&`; usar `C:\Users\DIEGO\.m2\wrapper\dists\apache-maven-3.9.9\977a63e90f436cd6ade95b4c0e10c20c\bin\mvn.cmd` cuando `mvn` no esté en PATH).

---

## 2. Fuentes base de diseño (`contexto-sosfar/fuentes/`)
1. [`fuentes/Arquitectura_Sistema_Farmacia_Moderno.md`](./fuentes/Arquitectura_Sistema_Farmacia_Moderno.md) — Arquitectura ERP moderna POS + Almacén FEFO + Kardex.
2. [`fuentes/farmacia_modelo_unificado_v2.sql`](./fuentes/farmacia_modelo_unificado_v2.sql) — Esquema PostgreSQL v2.1 (stock entero base, `NUMERIC(12,2)` / `NUMERIC(14,4)`, precios `price_incl_igv`, `inventory_movements` append-only).
3. [`fuentes/skills_backend_farmacia.md`](./fuentes/skills_backend_farmacia.md) — Reglas FEFO (`FOR UPDATE` ordenado por `product_id`), `BigDecimal` estricto, SUNAT outbox, Flyway, Argon2id/RBAC y pruebas.

---

## 3. Estado actual implementado (Commit `61ff2ba`)

### 3.1 Backend (`farmacia-system/backend/src/main/java/pe/farmacia/erp`) — Java 21 + Spring Boot 3.4.0
- `common/`: `BusinessException`, `GlobalExceptionHandler` (RFC 7807), `CorsConfig`, `OpenApiConfig`, `MoneyAndTaxCalculator` (`BigDecimal`), `SupervisorAuditService`, `SecretCryptoService` (AES-256-GCM; exige `APP_CRYPTO_KEY` >= 32 bytes en `prod`).
- `modules/auth/`: `AuthController` / `AuthService` (login Argon2id sin enumeración, reinicio de contador tras bloqueo expirado, detección de reutilización de refresh tokens revocados con revocación familiar, autogestión `GET/PUT /api/v1/auth/profile` con clave mín. 8 chars y revocación de sesiones previas, protección del último `ADMIN` activo), `AuthSecurityConfig`, `JwtAuthenticationFilter`, `JwtTokenService` (fail-fast `prod`), `InitialAdminProvisioner`.
- `modules/admin/`: `AdminMasterController` / `AdminMasterService` (`/api/v1/admin/*`): Datos de Empresa/Sede (`GET/PUT /api/v1/admin/branch`), configuración SUNAT (`SIMULATED` bloqueado en `prod`) + PKCS#12 cifrado, Proveedores, Cajas y Series, Usuarios y Roles (protección último `ADMIN`, restricción `supervisorPin` a `ADMIN`/`QF`).
- `modules/customers/`: `ThirdPartyController` (`@Valid` cliente, DNI/RUC/CE, RBAC `creditLimit > 0`, rechazo duplicados sin sobrescritura, paginación `page`/`size`), `ReceivableController`/`Service` (abonos `CASH` exigen caja abierta propia del actor en la sede, paginación).
- `modules/sales/`: `SaleController`/`Service` (aislamiento `branchId`/`warehouseId`, validación dueño `cashSession`, cálculo server-side `cashChange`, lock `FOR UPDATE` crédito, nombre + DNI/CE obligatorio en psicotrópicos, bloqueo NC con abonos cobrados, anulación interna `NOTA_VENTA` sin consumir serie fiscal NC), `CashSessionController`/`Service` (turno por usuario+sede, PIN obligado al cerrar caja ajena, descuento de devoluciones en efectivo cross-session).
- `modules/billing/`: `SunatBillingController/Service`, `SunatOutboxWorker` (recuperación `SENT` >5 min, fallos de red en `PENDING`/`NET_ERR` sin `REJECTED`, secuencias atómicas `sunat_daily_sequences` RC/RA, bloqueo `SIMULATED` en `prod`).
- `modules/lookup/`: `DocumentLookupController` / `DocumentLookupService` (`/api/v1/lookup/dni/{dni}` y `/api/v1/lookup/ruc/{ruc}` con validación Módulo 11 SUNAT, soporte `apis_net_pe` v2/v1 y `decolecta` vía `PERU_API_TOKEN`, caché 24 h y respaldo en directorio local).
- `modules/catalog/`: `CatalogController`, `CatalogService` (`POST/PUT /api/v1/catalog/products` incluido `digemidCode`, `POST /products/{id}/presentations`, `PATCH /presentations/{id}/price`, `price-history`, y CRUD de Maestros Farmacéuticos `GET/POST/PUT /laboratories`, `/therapeutic-actions`, `/active-ingredients`).
- `modules/inventory/`, `modules/purchases/`, `modules/orders/`, `modules/sales/`, `modules/customers/`: FEFO concurrente, compras multi-ítem PEN/USD COSP + anulación + CxP, preventas, POS + NC, CxC + arqueo de turno.
- `modules/sales/`: `SaleService` (`getThermalTicket` mapea explícitamente `paymentMethod`, `cashReceived`, `cashChange`, `referenceCode`), `CashSessionService`.
- `modules/billing/`: `SunatBillingController/Service`, `SunatOutboxWorker`, `UblXmlGenerator`, `XmlDigitalSigner` (XMLDSig PKCS#12), `RealSunatSoapBillingGateway`, `SimulatedOseBillingGateway`, `RoutingBillingGateway`.
- `modules/reports/`: `ReportController`, `InvariantCheckService`, `DigemidComplianceController/Service` (`/api/v1/reports/digemid/*`: Precios OPPF + Excel, Balance Trimestral Psicotrópicos D3/D4 + Excel, Farmacovigilancia CENAFyT + Excel, Saldos Descartables/Bajas DIRIS con baja Kardex opcional + Excel, Cambios Administrativos DIRIS + Excel).

### 3.2 Base de Datos, Migraciones Flyway y Seguridad Prod (PostgreSQL 16)
- `classpath:db/migration` (se ejecuta en **todos** los perfiles, incluido `prod`):
  - `V1__init_schema.sql` (incluye triggers Kardex `kardex_no_update_delete` y `kardex_no_truncate`),
  - `V2__init_base_organization.sql` (solo sede 001, almacenes, caja y series — **sin usuarios ni productos demo**),
  - `V3__idempotency_and_audit_hardening.sql`, `V4__rbac_permissions_and_auth.sql` (14 permisos RBAC),
  - `V5__credit_note_factura_series.sql`, `V6__user_ui_preferences.sql`, `V7__sunat_xml_cdr_evidence.sql`,
  - `V8__sunat_config_and_admin_hardening.sql` (`sunat_billing_config`),
  - `V9__enforce_least_privilege_grants.sql` (refuerzo idempotente para `sosfar_app`),
  - `V10__digemid_compliance_reports.sql` (`products.digemid_code`, `pharmacovigilance_reports`, `disposal_records`, `admin_regulatory_changes` + grants `sosfar_app`),
  - `V11__sunat_sequences_and_hardening.sql` (`sunat_daily_sequences` atómicas RC/RA, `sales.voided_cash_session_id` + grants `sosfar_app`).
- `classpath:db/seed` (cargado **solo** en `dev` y `test`):
  - `V2_1__seed_demo_data.sql` (`admin`, `qf`, `cajero1`, `vendedor1`, `almacen1` con hashes `$argon2id$` reales y catálogo/lotes demo).
- Perfiles Spring: `application.yml` (default `prod`, cero fallbacks de `DB_PASSWORD` o `JWT_SECRET`), `application-prod.yml` (Swagger deshabilitado, migrador separado `DB_MIGRATOR_USER`), `application-dev.yml`, `application-test.yml`.
- Scripts BD/Infra: `farmacia-system/database/prod_least_privilege_role.sql`, `init_least_privilege.sh`, `docker-compose.yml` y `docker-compose.prod.yml` (PostgreSQL 16), `render.yaml` (`prod` + PostgreSQL 16), `legacy/` (archivos VB6 movidos), `.github/workflows/ci-security.yml`, `README.md`.

### 3.3 Frontend (`farmacia-system/frontend/src`) — React 18 + TypeScript + Vite
- Tema por defecto clínico **Verde Botica (`#0F766E`)**, `Modal` con focus trap estable (`onCloseRef` evita pérdida de foco al tipear), `TabQuickSearch` (`Ctrl+K`), `MdiTopBar` adaptativo con `ResizeObserver` (desplegable `Más (N)` para módulos excedentes y menú de usuario con accesos directos a Datos de la Empresa, Maestros Farmacéuticos y Administración Directa sin ocultar opciones a la derecha), `CompanyBranchAdminPanel` (datos de empresa con consulta SUNAT y vista previa de ticket 80mm), `ThermalTicket80mmModal` con etiquetas de pago en español (`EFECTIVO`, `YAPE`, `PLIN`, `TARJETA`, `TRANSFERENCIA`, `CRÉDITO`) y referencia, `React.lazy` + `manualChunks` (`0` warnings >500 kB), cola offline (`offlineQueue.ts`), buscadores en Kardex + alertas de error/permisos (`ReportsModule`), `MyProfilePanel` + `UsersAdminPanel` + `SuppliersAdminPanel` + `CustomersModule` con botones **RENIEC / SUNAT** (`documentLookup.ts`), `PharmaMastersPanel` (CRUD de Laboratorios, Acciones Terapéuticas y Principios Activos/DCI en `CatalogModule` y `SettingsModule`, con `broadcastDataChange()` sincronizando `masters` y alta de productos tolerante a maestros vacíos en `prod`), modal de producto amplio (`ProductDetailModule` edición + múltiples presentaciones), y correcciones UX/UI Fase 1 en `PosModule` (secuencia de búsqueda/Enter para lector de barras, bloqueo de atajos con modal PIN descuento, edición libre de cantidad con `try/catch` FEFO, Deshacer al vaciar carrito, `scrollIntoView`, filtros visibles bajo 1280px), `InventoryModule`/`PurchasesModule` (sin valores demo precargados) y eliminación de textos `"Demo: 1234"` + errores persistentes hasta cierre manual.

- `LoginScreen.tsx` rediseñado con imagen local de farmacia desenfocada (`src/assets/pharmacy-login-bg.png`), cruz médica esmeralda, iconos y toggle ver/ocultar contraseña, botón gradiente e indicadores de seguridad.
- `PosModule.tsx`, `PosDiscountPinModal.tsx`, `PosCreditNoteModal.tsx`, `PosPsychotropicModal.tsx`, `DesignSystem.tsx`: buscador remoto de clientes (`/api/customers?q=...` sin límite a 50), campo `supervisorUsername` en modales PIN, DNI/CE obligatorio en psicotrópicos y badges `text-xs`.
- `docker-compose.prod.yml`: servicio `backend` cambiado de `ports` a `expose: ["8080"]` (interno tras Nginx).
- `ReportsModule` incluye `7. Cumplimiento DIGEMID` (`DigemidCompliancePanel.tsx`) con los 5 reportes regulatorios (OPPF mensual, Balance Trimestral Psicotrópicos D3/D4, Farmacovigilancia eReporting, Saldos Descartables y Cambios Administrativos DIRIS/DIRESA) y exportación Excel, más campo `digemidCode` en `CatalogModule` y `ProductDetailModule`.

### 3.4 Documentación Word generada (`docs/`)
- `docs/Documentacion_Implementacion_SOSFAR.docx` (`v2.0` con Endurecimiento de Auditoría Caja/Seguridad/SUNAT, Login visual, Reportes DIGEMID, Datos de Empresa, Ticket 80mm, UX/UI Fase 1, Maestros Farmacéuticos y Navbar responsivo, con 3 diagramas en Sección 12)
- `docs/Manual_Usuario_SOSFAR.docx` (`v2.0`, con diagramas operativos, Login farmacéutico, búsqueda remota de clientes y los 5 reportes DIGEMID/DIRIS/CENAFyT)
- `docs/diagrams/`: `flujo_pos_fefo_sunat.png`, `flujo_compras_almacen_kardex.png`, `flujo_seguridad_auth_lookup.png`
- Generador local en scratch: `C:\Users\DIEGO\.gemini\antigravity\brain\426f4180-6647-45a9-b76e-6aaad50e1d99\scratch\generate_docs.py`.

---

## 4. Comandos de verificación (todos pasando tras el último cambio)
- **Backend (`mvn test` contra `farmacia_erp_test` en puerto `5433`):** `50/50` tests pasando (`BUILD SUCCESS`, incluye `AuditHardeningIntegrationTest`, `DigemidComplianceIntegrationTest`, `AdminAndOpenApiIntegrationTest`, `ArchitectureRulesTest`, `P0`, `P1`, `P2`, `SaleValidationIntegrationTest`, `FefoConcurrencyIntegrationTest`). En PowerShell:
  ```powershell
  cd "d:\Antigravity projects\DIEGOGO\farmacia-system\backend"
  $env:TEST_DB_PASSWORD="Admin123"
  $env:TEST_JWT_SECRET="TestOnlyJwtSecretKeyWithMoreThan32BytesLength2026!"
  & "C:\Users\DIEGO\.m2\wrapper\dists\apache-maven-3.9.9\977a63e90f436cd6ade95b4c0e10c20c\bin\mvn.cmd" test
  ```
- **Frontend (`npm test` + `npm run build` + `npm run audit`):**
  - Vitest: `3/3` archivos, `8/8` tests pasando (`posCalculations`, `uuid`, `offlineQueue`).
  - Build: `tsc -b && vite build` sin errores (`1619` módulos).
  - Auditoría runtime: `npm run audit` (`--omit=dev --audit-level=high`) -> `found 0 vulnerabilities`.

---

## 5. Últimos commits en `main` (pendientes de push por el usuario)
- `61ff2ba` — `docs: update Word docs v1.6 with RENIEC/SUNAT lookup APIs and embedded system flowcharts`
- `72c5f40` — `feat(lookup): add RENIEC DNI and SUNAT RUC lookup APIs with auto-fill for users, suppliers and customers`
- `60e63f1` — `fix(ui): prevent checkbox overflow in new product catalog modal`
- `600c651` — `docs: update implementation doc and user manual v1.5 with security hardening, Ctrl+K tab search, profile edit and reports fix`
- `fedfe63` — `chore(security,infra): enforce prod profile, strip secret defaults, split Flyway seed, least-privilege DB, PG16, README and CI audits`
- `c9fbebd` — `feat(ux,auth): add Ctrl+K tab quick search, self-profile editing and admin username/password editing`
- `da1ffe3` — `fix(reports): eliminate PostgreSQL untyped NULL filters and harden ReportsModule UI`

---

## 6. Siguiente tarea pendiente para el próximo chat
1. Sin bloqueos pendientes de Maestros Farmacéuticos ni Navbar ADMIN. Opcionalmente evaluar en el futuro CRUD de `pharmaceutical_forms` y `units_of_measure` si el negocio requiere nuevas formas farmacéuticas o unidades SUNAT desde UI.
