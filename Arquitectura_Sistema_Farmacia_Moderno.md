# Especificación Funcional y Arquitectura Técnica: Sistema Moderno de Gestión de Farmacia (POS + Almacén + FEFO)

> **Propósito del documento:** Este documento sistematiza todo el conocimiento de dominio, reglas de negocio y lecciones aprendidas del sistema legado (**SOSCLI NET® / SOSFAR NET® / FARMADT**) para diseñar y construir desde cero un sistema de farmacia propio en **tecnología moderna**, escalable, rápido y sin deuda técnica.

---

## 1. Visión General y Alcance

Un sistema de farmacia real en Perú debe soportar dos modalidades que pueden coexistir en la misma plataforma:

1. **Farmacia / Botica Comercial (Modo FARMADT):**
   * Venta directa en mostrador (alta velocidad por teclado y código de barras).
   * Flujo de **Preventa (Pedidos) $\rightarrow$ Caja** para locales con alto tráfico.
   * Manejo de fracciones (caja vs. blíster/unidad), descuentos, incrementos, impulsación/comisiones y pagos múltiples (Efectivo, Tarjeta, Yape, Plin, Transferencia, Crédito, Nota de Crédito).
2. **Farmacia Clínica / Hospitalaria (Modo EPPS Del Pilar — opcional por configuración):**
   * Recetas vinculadas a atenciones (Ambulatorio, Emergencia, Hospitalización, Centro Quirúrgico).
   * Pre-liquidación editable antes de facturar, seguros, coaseguros, deducibles y guías internas.

### Principios de Diseño (Lecciones del sistema legado)
| Problema en el sistema legado (VB6 + SQL 2000) | Solución en el sistema moderno |
|---|---|
| Tablas anuales separadas (`FMST2025`, `FMST2026`) con columnas `IN00..IN12` y `SL00..SL12` | Modelo continuo multi-año con tabla de saldos (`stock_balances`) + libro mayor inmutable de movimientos (`inventory_movements`). |
| Fechas de vencimiento guardadas como `VARCHAR` (`dd/mm/yyyy`) | Tipo de dato nativo `DATE` / `TIMESTAMPTZ` (ISO-8601). Cero errores por idioma o días > 12. |
| Múltiples lotes serializados en texto (`LOTESDET = "L1:3\|L2:2"`) | Tabla relacional pivote (`sale_item_batches`) con integridad referencial. |
| Marcas `(M)` en texto para distinguir ventas editables de firmes | Máquina de estados explícita (`DRAFT` $\rightarrow$ `RESERVED` $\rightarrow$ `CONFIRMED` $\rightarrow$ `VOIDED`). |
| Tablas sin índices y consultas N+1 desde el cliente | Esquema indexado desde el día 1 + consultas set-based / APIs paginadas. |
| Confusión de precios con/sin IGV según pantalla | Convención única de precios (siempre base imponible + `tax_rate` explícito) y motor centralizado de cálculo en el Backend. |

---

## 2. Arquitectura Tecnológica Recomendada

```mermaid
flowchart LR
    subgraph Cliente["Capa de Presentación (POS & Backoffice)"]
        Web["App Web / Desktop (React + TypeScript / Electron o Tauri)"]
        Print["Agente Local de Impresión (ESC/POS Térmica 80mm)"]
        Scanner["Lector Código de Barras (HID)"]
    end

    subgraph Backend["Capa de Servicios (Monolito Modular Spring Boot 3)"]
        API["Backend (Java 21 LTS + Spring Boot 3.4)"]
        Auth["Spring Security & RBAC (JWT + Roles + PIN Supervisor)"]
        FEFO["Motor FEFO & Inventario (@Transactional + PESSIMISTIC_WRITE)"]
        Billing["Módulo Facturación Electrónica (UBL 2.1 + XAdES-BES)"]
        Reports["Motor de Reportes (SQL Nativo + Apache POI Excel + OpenPDF)"]
    end

    subgraph Datos["Capa de Datos e Integraciones"]
        DB[("PostgreSQL 18 / 16+ (Flyway Migrations + pg_trgm)")]
        SUNAT["OSE / SUNAT (Boletas, Facturas, NC, GRE)"]
        RENIEC["API DNI / RUC (RENIEC / SUNAT)"]
    end

    Scanner --> Web
    Web <--> API
    Web --> Print
    API --> Auth
    API --> FEFO
    API --> Billing
    API --> Reports
    FEFO <--> DB
    Reports <--> DB
    Billing <--> SUNAT
    API <--> RENIEC
```

### Stack Definitivo Elegido
* **Base de Datos:** **PostgreSQL 16/18** (soporte nativo para `SELECT ... FOR UPDATE`, índices parciales, `JSONB` para auditoría y `pg_trgm` para búsqueda instantánea de medicamentos en < 20 ms) gestionado con **Flyway Migrations**.
* **Backend:** **Java 21 LTS + Spring Boot 3.4** estructurado como **Monolito Modular** (módulos: `catalog`, `inventory`, `purchases`, `orders`, `sales`, `customers`, `users`, `billing`, `reports`).
  * **Acceso a Datos Híbrido:** **Spring Data JPA (Hibernate)** para operaciones transaccionales limpias (`@Lock(LockModeType.PESSIMISTIC_WRITE)`) + **Consultas SQL Nativas** para Kardex por Lote, Semáforo de Vencimientos y Reportes Valorados (sin tablas `TEMPORAL`).
  * **Exactitud Financiera:** uso estricto de `BigDecimal` para precios, fracciones, IGV y Costo Promedio Ponderado (`COSP`).
* **Frontend POS & Backoffice:** **React 19 + TypeScript + Vite + TailwindCSS** en navegador web, conectado a un agente local ligero (`localhost:9100`) para impresión directa en ticketera térmica de 80 mm (ESC/POS).
  * **Regla de oro de UX:** conservar la velocidad de VB6 con **navegación 100% por teclado** (`F2` buscar, `Enter` avanzar campos, `F6` historial cliente, `F8` guardar pedido, `F12` cobrar, `Esc` cancelar).
* **Facturación Electrónica (Perú):** generación de XML UBL 2.1, firma digital nativa Java (`javax.xml.crypto.dsig` XAdES-BES) y envío a OSE/SUNAT de forma asíncrona con cola de reintentos.

---

## 3. Modelo de Datos Relacional (Fuente de Verdad: Modelo Unificado v2.1)

> El DDL completo y ejecutable se encuentra en [farmacia_modelo_unificado_v2.sql](file:///d:/Antigravity%20projects/DIEGOGO/farmacia_modelo_unificado_v2.sql) y en la migración de Flyway [V1__init_schema.sql](file:///d:/Antigravity%20projects/DIEGOGO/farmacia-system/backend/src/main/resources/db/migration/V1__init_schema.sql).

### Decisiones Clave del Modelo v2.1 (33 Tablas en 9 Dominios)
1. **Separación de `lots` (identidad global del lote por producto) y `lot_stock` (existencia por almacén):**
   * `lots (id, product_id, lot_code, expiration_date, is_auto_generated)` es único por `(product_id, lot_code)`.
   * `lot_stock (warehouse_id, lot_id, stock_initial, stock_base, entry_date, unit_cost_entry, status)` guarda la existencia en cada almacén. Al transferir entre almacenes (`warehouse_transfers`), se mueve el **mismo `lot_id`**.
2. **Presentaciones múltiples (`product_presentations`) y Códigos de Barras por Presentación (`product_barcodes`):**
   * Un producto puede venderse en `UND` (`factor_base=1`), `BLIS` (`factor_base=10`) y `CAJA` (`factor_base=100`), cada una con su propio `price_incl_igv` y su propio código de barras.
3. **Eliminación de dependencias transitivas (3FN):**
   * `tax_types (code, rate, sunat_afectacion_code)` centraliza las tasas de IGV.
   * `stock_balances (warehouse_id, product_id, stock_base, avg_cost, last_cost)` mantiene el costo promedio por almacén y actúa como **semáforo de bloqueo `SELECT ... FOR UPDATE` ordenado por `product_id`** para evitar deadlocks entre cajas.
   * `receivables` / `receivable_payments` y `payables` / `payable_payments` normalizan cuentas por cobrar y por pagar.
4. **Kardex Inmutable (`inventory_movements`) con Trigger en PostgreSQL:**
   * Los triggers `kardex_no_update_delete` y `kardex_no_truncate` prohíben cualquier `UPDATE` o `DELETE` físico en el Kardex. Toda anulación genera un movimiento inverso con `reverses_movement_id`.
5. **Reemplazo relacional de `LOTESDET` (`sale_item_lots`):**
   * Con llave foránea compuesta `FOREIGN KEY (warehouse_id, lot_id) REFERENCES lot_stock (warehouse_id, lot_id)` y `UNIQUE (sale_item_id, lot_id)`.
6. **Cumplimiento DIGEMID y SUNAT:**
   * `psychotropic_register` vincula cada ítem psicotrópico vendido con el médico (`doctors.cmp_number`), código de receta y paciente.
   * `sunat_submissions` y `sunat_submission_items` soportan envío individual, resumen diario (`DAILY_SUMMARY`) y comunicación de baja (`VOID_COMMUNICATION`).

---

## 4. Reglas de Negocio Críticas

### 4.1 Motor FEFO + Concurrencia Real (Sin colisiones entre cajas)
1. **Regla de ordenamiento:**
   * Primero los lotes con `stock_current > 0` y `expiration_date >= CURRENT_DATE` (configurable si se permite alerta/venta de próximos a vencer), ordenados por:
     1. `expiration_date ASC` (**FEFO**: primero el que vence antes).
     2. `entry_date ASC, id ASC` (**FIFO** como desempate cuando dos lotes vencen el mismo día).
2. **Pre-visualización en memoria (al armar o editar una venta):**
   * El POS consulta el reparto sugerido por FEFO sin escribir en BD.
   * Si se edita una venta ya guardada en estado editable (`DRAFT`/atención clínica), el cálculo suma virtualmente las cantidades que esa propia venta ya tenía asignadas en `sale_item_batches`, evitando devolver y re-descontar en BD antes de confirmar.
3. **Descuento atómico al cobrar (Concurrencia entre 2+ cajas):**
   * Dentro de una sola transacción SQL (`BEGIN TRANSACTION`):
     1. Bloquear las filas de `batches` del producto con `SELECT ... FROM batches WHERE warehouse_id = $1 AND product_id = $2 AND stock_current > 0 ORDER BY expiration_date ASC, id ASC FOR UPDATE`.
     2. Re-evaluar FEFO contra el saldo bloqueado en ese milisegundo exacto.
     3. Descontar `stock_current` en `batches`, insertar en `sale_item_batches` y registrar `inventory_movements`.
     4. `COMMIT` (si cualquier paso falla o falta stock, `ROLLBACK` automático completo).

### 4.2 Autogeneración de Lotes (Operación sin lote impreso)
* Si el operador ingresa fecha de vencimiento pero deja `batch_code` vacío (común en reajustes o migraciones):
  * El sistema sugiere automáticamente `SL-DDMMYY` (ej. `SL-121127`), resaltando el texto en el input para que pueda sobrescribirse con una sola tecla si sí existe lote físico.
  * Si ya existe `SL-121127` para ese producto y almacén, agrega sufijo incremental (`SL-121127-2`, `SL-121127-3`).

### 4.3 Fraccionamiento (Caja vs. Unidad)
* **Todo stock y movimiento en BD se guarda en la unidad mínima** (ej. tabletas).
* Si `conversion_factor = 100` (1 caja = 100 tabletas):
  * Compra de 2 cajas + 1 caja bonificada $\rightarrow$ ingresan `300` tabletas al lote.
  * Venta de 1 caja $\rightarrow$ descuenta `100` tabletas; venta de 10 tabletas $\rightarrow$ descuenta `10` tabletas.
  * En pantalla se puede mostrar el saldo en formato legible: `2 Cajas + 90 Tab (290 und)`.

### 4.4 Costo Promedio Ponderado (COSP) y Bonificaciones en Compras
Cuando ingresa una compra con cantidad $Q_{\text{comp}}$, bonificación $Q_{\text{boni}}$ y costo total neto de compra $C_{\text{total}}$:
* Cantidad total que entra al lote: $Q_{\text{ing}} = Q_{\text{comp}} + Q_{\text{boni}}$.
* Nuevo costo promedio ponderado:
  $$\text{COSP}_{\text{nuevo}} = \frac{(S_{\text{ant}} \times \text{COSP}_{\text{ant}}) + C_{\text{total}}}{S_{\text{ant}} + Q_{\text{ing}}}$$
* La bonificación aumenta el stock físico del lote y reduce el costo promedio unitario de forma exacta.

### 4.5 Flujo Preventa (Pedido) $\rightarrow$ Caja
```mermaid
sequenceDiagram
    actor Vendedor
    actor Cajero
    participant POS as Frontend POS
    participant API as Backend API
    participant DB as Base de Datos

    Vendedor->>POS: Busca producto (Nombre / Principio Activo / Acción Terap.)
    POS->>API: GET /products/search?q=...
    API-->>POS: Lista + Stock disponible + Precio + Alternativos
    Vendedor->>POS: Registra Pedido
    POS->>API: POST /orders
    API->>DB: Inserta orders + order_items (status = PENDING, SIN descontar stock)
    API-->>POS: Ticket corto #0042

    Cajero->>POS: Ingresa Ticket #0042
    POS->>API: GET /orders/ticket/0042
    API-->>POS: Detalle del pedido + sugerencia FEFO
    Cajero->>POS: Selecciona medio(s) de pago y cobra (F12)
    POS->>API: POST /sales (desde order_id)
    API->>DB: BEGIN -> FOR UPDATE batches -> Descuenta FEFO -> Registra Sale + Movements -> Order = BILLED -> COMMIT
    API-->>POS: Comprobante + XML SUNAT en cola
    POS->>POS: Imprime ticket 80mm
```

### 4.6 Anulaciones y Notas de Crédito (Auditoría Inmutable)
* **Nunca usar `DELETE` físico** sobre ventas o compras confirmadas.
* **Anular / Nota de Crédito de Venta:**
  * Cambia el estado de la venta (o emite Nota de Crédito vinculada) y genera movimientos compensatorios (`CREDIT_NOTE` / `VOID_REVERSAL`) devolviendo la cantidad **exacta a cada `batch_id`** registrado en `sale_item_batches`.
* **Editar / Anular Compra o Reajuste:**
  * Validar primero si el lote aún tiene stock suficiente para revertirse (no permitir anular una compra cuyo lote ya fue vendido, salvo autorización de administrador con ajuste compensatorio).

---

## 5. Módulos Funcionales del Sistema

1. **POS Mostrador & Caja:**
   * Búsqueda instantánea (< 100 ms) por nombre comercial, principio activo, acción terapéutica, laboratorio o código de barras.
   * Visualización de **sustitutos/genéricos** (mismo principio activo con stock > 0) cuando un producto está agotado.
   * Alertas visuales de **stock mínimo**, **lotes próximos a vencer** (30/60/90 días) y **psicotrópicos** (modal obligatorio para CMP y datos de receta).
   * Pagos mixtos (ej. S/ 20 Yape + S/ 30 Efectivo), cálculo de vuelto, apertura/cierre y arqueo de caja por cajero/turno.
2. **Preventa (Pedidos):**
   * Emisión de ticket rápido, listado de pedidos pendientes del día, vencimiento automático de pedidos no cobrados al cierre del día.
3. **Compras e Ingresos:**
   * Registro de facturas/boletas/guías de proveedores, bonificaciones, descuentos en cascada (`dsct1`, `dsct2`), actualización de `COSP`, precios de venta y creación/incremento de lotes.
4. **Control de Almacén:**
   * Apertura de inventario (`37`).
   * Reajustes de ingreso (`08`) y salida (`09`) con motivo obligatorio y selector de lote (`Fecha | Lote`), bloqueando salidas que excedan el saldo del lote.
   * Transferencias entre almacenes/sedes (descuenta del lote en almacén origen y crea/suma el mismo lote y vencimiento en almacén destino).
   * Toma de inventario físico (conteo ciego con opción ocultar stock, filtro por laboratorio, activos/inactivos y generación automática de reajustes por diferencias).
5. **Reportes y Analítica:**
   * **Kardex por Lote y Vencimiento** (modos FEFO / FIFO, vista detallada de movimientos vs. vista de saldos, toggle mostrar vencidos/stock 0).
   * **Kardex Físico y Valorado** (excluyendo preventas/pedidos no cobrados).
   * **Semáforo de Vencimientos** (vencidos en rojo, $\le 30$ días naranja, $\le 90$ días amarillo, con filtro por laboratorio y almacén).
   * **Rentabilidad, Ventas por Vendedor, Impulsación/Comisiones y Libro de Psicotrópicos (DIGEMID)**.
6. **Seguridad y Auditoría:**
   * Roles: `VENDEDOR`, `CAJERO`, `ALMACEN`, `QUIMICO_FARMACEUTICO`, `ADMINISTRADOR`.
   * Permisos granulares (quién puede dar descuentos, cambiar precios, anular comprobantes, hacer reajustes o ver costos).
   * Bitácora de auditoría (`audit_logs`) con usuario, fecha/hora, acción, valor anterior y valor nuevo.

---

## 6. Índices Obligatorios desde el Día 1

Lección directa de la auditoría en SQL Server 2000 (donde 0 índices causaban *Table Scans* constantes):

* `products`: `UNIQUE(sku)`, `INDEX(barcode)`, índice trigrama/Full-Text en `name`, `INDEX(laboratory_id)`, `INDEX(active_ingredient_id)`, `INDEX(therapeutic_action_id)`.
* `batches`: `UNIQUE(warehouse_id, product_id, batch_code)`, índice parcial `INDEX(warehouse_id, product_id, expiration_date, id) WHERE stock_current > 0` (hace que el motor FEFO sea $O(\log n)$ instantáneo).
* `inventory_movements`: `INDEX(warehouse_id, product_id, created_at)`, `INDEX(batch_id, id)`, `INDEX(document_type, document_id)`.
* `sales`: `UNIQUE(doc_type, series, number)`, `INDEX(created_at, status)`, `INDEX(order_id)`.
* `orders`: `INDEX(status, created_at)`, `INDEX(ticket_number, created_at)`.

---

## 7. Plan de Migración desde el Sistema Legado (Sin parar la farmacia)

1. **Fase 1 — Limpieza y Catálogo:** migrar `LABORATORIOS`, `FPRIACT`, `FACCTERAP`, proveedores, clientes y maestro de productos (`FMST2026`), normalizando `conversion_factor` (`UNDS`), `tax_type` (`IGVE`) y precios base.
2. **Fase 2 — Corte de Inventario Inicial:** en un corte de fin de día, migrar los saldos vigentes de `LOTECAB` (y los productos sin lote desde `FMST2026` usando `MIG-<codt>`) hacia `batches` e insertar un movimiento único de `OPENING` en `inventory_movements`.
3. **Fase 3 — Operación en Paralelo / Piloto (1 semana):** validar cuadre de caja diaria, emisión de comprobantes SUNAT y coincidencia entre `stock_balances` y la suma de `batches`.
4. **Fase 4 — Apagado del Legado:** conservar la BD antigua en modo solo lectura para consultas históricas de años anteriores.

---

## 8. Hoja de Ruta Sugerida para Construirlo (MVP por Sprints)

* **Sprint 1 (Fundación):** Auth/Roles, Catálogo de Productos, Laboratorios, Principios Activos, Almacenes e Inventario Inicial (`batches`).
* **Sprint 2 (Almacén):** Compras (con bonificación y COSP), Reajustes (`08`/`09`), Transferencias y Autogeneración de Lotes.
* **Sprint 3 (Ventas y POS):** Motor FEFO con concurrencia (`FOR UPDATE`), POS rápido por teclado, Preventa (Pedidos) $\rightarrow$ Caja, Pagos múltiples e impresión térmica.
* **Sprint 4 (SUNAT y Reportes):** Integración OSE/SUNAT (Boleta, Factura, NC), Kardex por Lote, Semáforo de Vencimientos, Toma de Inventario y Cierre de Caja.
* **Sprint 5 (Extras):** Impulsación/Comisiones, Libro de Psicotrópicos (DIGEMID) y módulo clínico (si se requiere para clínica).
