# Skills de diseño de backend: sistema de farmacia (POS + almacén + FEFO)

Cada bloque está escrito como un `SKILL.md` (nombre, cuándo usarlo, reglas). Puedes pegarlos en tu agente de código (Antigravity, Claude Code, etc.) como instrucciones del proyecto, o separarlos en carpetas `skills/<nombre>/SKILL.md`.

Stack asumido: Java + Spring Boot (monolito modular), PostgreSQL, Flyway. Verifica versiones vigentes antes de fijarlas.

---

## 1. `inventory-fefo-concurrency`
**Cuándo usarla:** cualquier código que descuente, ingrese, transfiera o ajuste stock.

**Reglas**
1. Todo stock se guarda en **unidad base (INTEGER)**. Las presentaciones (caja, blíster) se convierten en el borde de la API.
2. Orden de bloqueo fijo: ordena los productos de la operación por `product_id` y haz `SELECT ... FOR UPDATE` sobre `stock_balances` en ese orden. Esto evita deadlocks entre cajas.
3. Después del bloqueo, reparte por FEFO: `expiration_date ASC, entry_date ASC, lot_id ASC`, solo lotes con `stock_base > 0` y no vencidos (salvo configuración explícita).
4. En una sola transacción: descontar `lot_stock`, actualizar `stock_balances`, insertar `sale_item_lots` e `inventory_movements`. Si falta stock, `ROLLBACK` completo y error de negocio claro.
5. `inventory_movements` es **append-only**. Las correcciones son filas de reversa (`reverses_movement_id`), nunca UPDATE/DELETE.
6. Guarda `lot_balance_after` y `product_balance_after` en cada movimiento, calculados dentro de la misma transacción.
7. Anular una compra: si hubo movimientos posteriores, **recalcula el costo promedio desde el kardex**; no restaures `previous_avg_cost` a ciegas.
8. La vista de preventa nunca reserva stock; en caja se **revalida stock y precio** y se avisa si cambiaron.

**Prohibido:** calcular stock sumando en el cliente; permitir `stock_base < 0`; descontar fuera de transacción.

---

## 2. `money-and-tax-calculation`
**Cuándo usarla:** precios, IGV, descuentos, totales, costo promedio.

**Reglas**
1. Un **único motor de cálculo** en backend (un servicio, sin duplicarlo en el frontend ni en reportes).
2. `BigDecimal` siempre; nunca `double`/`float`. Define escala y `RoundingMode` explícitos en una sola clase utilitaria.
3. Convención de precio: se guarda el **precio público con IGV**; la base se deriva (`precio / (1 + tasa)`) y se congela por línea en `sale_items`.
4. Define y documenta si el redondeo es por línea o por comprobante, y que la suma de líneas coincida con la cabecera. Valida contra la guía de tu OSE/SUNAT; los descuadres de centavos son rechazos típicos.
5. Costo promedio ponderado **por almacén**, con 4 decimales. Congela `unit_cost_snapshot` en cada venta.
6. Pruebas con casos límite: descuentos en cascada, bonificaciones, fracciones (10 tabletas de una caja de 100), exonerados mezclados con gravados.

---

## 3. `sales-transaction-flow`
**Cuándo usarla:** cobro, anulación, notas de crédito, series de comprobantes.

**Reglas**
1. Un endpoint de cobro = **una transacción**: validar turno de caja abierto, bloquear y repartir lotes, numerar el comprobante, registrar pagos, marcar la preventa como `BILLED`, encolar el envío SUNAT.
2. Numeración: `UPDATE document_series SET current_number = current_number + 1 ... RETURNING` dentro de la misma transacción. Series por caja (B001, B002) para reducir contención.
3. **Idempotencia**: `POST /sales` acepta una `Idempotency-Key` (UUID generado por el POS). Un reintento tras un corte de red no debe duplicar la venta.
4. Nunca `DELETE` sobre ventas confirmadas. Anular = cambio de estado o nota de crédito + movimientos compensatorios, devolviendo a cada `lot_id` según `sale_item_lots`.
5. Máquina de estados explícita y validada en un solo lugar; transiciones inválidas lanzan error de dominio.
6. Psicotrópicos: la venta falla si falta médico/receta; el registro en `psychotropic_register` ocurre en la misma transacción.
7. Acciones sensibles (descuento sobre el límite, anulación, ajuste a la baja) exigen **PIN de supervisor** y quedan en `audit_log` con quién autorizó.

---

## 4. `sunat-billing-async`
**Cuándo usarla:** generación de XML, firma, envío, reintentos, CDR.

**Reglas**
1. Cobrar **no espera** a SUNAT/OSE. Patrón *outbox*: se inserta el registro en `sunat_submissions` dentro de la transacción de venta; un worker lo procesa aparte.
2. Reintentos con backoff exponencial y tope; estados claros (`PENDING`, `SENT`, `ACCEPTED`, `OBSERVED`, `REJECTED`). Los rechazos van a una bandeja visible para el administrador, no se pierden en logs.
3. Boletas por **resumen diario**; anulaciones por **comunicación de baja** o nota de crédito con motivo del catálogo SUNAT. Facturas, individuales.
4. `NOTA_VENTA` nunca entra a la cola.
5. Para el MVP, evalúa un **PSE/OSE con API** antes de firmar XML UBL 2.1 tú mismo (certificado digital, homologación y rechazos son el mayor costo oculto).
6. Guarda XML, hash y CDR enviados; son evidencia ante fiscalización.
7. Aísla la integración detrás de una interfaz (`BillingGateway`) para poder cambiar de proveedor.

---

## 5. `api-design-conventions`
**Cuándo usarla:** diseñar o modificar endpoints.

**Reglas**
1. REST orientado a recursos, versionado en la ruta (`/api/v1`). Contrato documentado con OpenAPI generado desde el código.
2. DTOs separados de las entidades JPA; nunca exponer entidades directamente.
3. Paginación en todo listado (cursor o `page/size` con tope máximo). Filtros y orden con lista blanca de campos.
4. Errores con formato único (RFC 7807 `application/problem+json`): `code` estable, mensaje legible para el cajero, detalle técnico solo en logs.
5. Validación en el borde (Bean Validation) y reglas de dominio en los servicios; no mezclar.
6. Cantidades siempre como entero en unidad base **más** `presentation_id`; el backend calcula la conversión.
7. Fechas ISO-8601; zona horaria de negocio `America/Lima` definida en un solo lugar.
8. Búsqueda de productos: endpoint dedicado, proyección ligera (id, nombre, presentación, stock, precio, alerta de vencimiento), sin N+1.

---

## 6. `database-migrations-flyway`
**Cuándo usarla:** cualquier cambio de esquema o de datos.

**Reglas**
1. Migraciones versionadas e **inmutables**: una migración ya aplicada nunca se edita; se agrega otra.
2. `spring.jpa.hibernate.ddl-auto=validate` en todos los entornos. El esquema lo manda Flyway, no Hibernate.
3. Cambios destructivos en dos pasos (agregar → migrar datos → retirar en un release posterior).
4. Constraints en la BD, no solo en código: `CHECK (stock_base >= 0)`, únicos parciales, FKs. La BD es la última línea de defensa.
5. Índices del día 1: parcial FEFO sobre existencia disponible, `pg_trgm` en nombre de producto, `inventory_movements (warehouse_id, product_id, created_at)`.
6. Revoca `UPDATE/DELETE` sobre `inventory_movements` al rol de la aplicación. Usa roles distintos para migraciones y para la app.
7. La migración de datos del sistema legado va en scripts separados, repetibles y con **reporte de cuadre** (conteos y sumas antes/después).

---

## 7. `security-and-audit`
**Cuándo usarla:** autenticación, permisos, trazabilidad.

**Reglas**
1. Contraseñas y PIN de supervisor con **argon2id**; bloqueo temporal tras intentos fallidos.
2. RBAC por permiso, no por rol codificado en `if`: ver costos, dar descuentos, anular, ajustar stock, cambiar precios. Un usuario puede tener varios roles.
3. JWT de vida corta con refresh controlado; revocación al desactivar un usuario.
4. `audit_log` (usuario, autorizador, acción, entidad, valor anterior y nuevo en JSONB) para: cambios de precio, anulaciones, descuentos fuera de límite, ajustes de inventario, cambios de permisos.
5. El **agente local de impresión** (`localhost`) debe autenticarse (token por sesión) y restringir orígenes (CORS/Origin), o cualquier página web podría imprimir en la ticketera.
6. Secretos (certificado digital, credenciales OSE) fuera del repositorio, en gestor de secretos o variables de entorno cifradas.
7. Datos personales de clientes y pacientes: mínimo necesario, sin registrarlos en logs.

---

## 8. `testing-strategy`
**Cuándo usarla:** antes de dar por terminada cualquier funcionalidad de stock, venta o facturación.

**Reglas**
1. **Testcontainers con PostgreSQL real** para pruebas de integración. H2 no reproduce bloqueos ni índices parciales.
2. Prueba de concurrencia obligatoria: N hilos vendiendo el mismo producto con stock limitado; resultado esperado: sin stock negativo, sin sobreventa, sin deadlocks.
3. **Invariantes verificables** (corre como prueba y como consulta de monitoreo):
   - `stock_balances.stock_base` = suma de `lot_stock.stock_base` por producto y almacén.
   - Saldo final del kardex = stock actual.
   - Suma de `sale_item_lots` por línea = `quantity_base` de la línea.
   - Total de cabecera = suma de líneas = suma de pagos.
4. Pruebas de dominio puras (sin Spring) para el motor de cálculo y la máquina de estados.
5. Pruebas de arquitectura (ArchUnit o Spring Modulith) para que los módulos (`catalog`, `inventory`, `sales`, `billing`...) no se acoplen entre sí de forma indebida.
6. Un conjunto de datos de prueba realista: lotes vencidos, mismo vencimiento, fracciones, bonificaciones, exonerados.

---

## 9. `resilience-and-operations`
**Cuándo usarla:** despliegue, caídas, respaldos, observabilidad.

**Reglas**
1. **Define el modo offline antes de programar**: servidor local en la botica (recomendado si el internet es inestable) o nube con cola local en el POS. Una botica que no puede cobrar sin internet es el riesgo operativo número uno.
2. Respaldos automáticos de PostgreSQL (base + WAL si es posible), copia fuera del local y **prueba de restauración periódica**. Un respaldo no probado no cuenta.
3. Logs estructurados (JSON) con `request_id`, usuario y caja; sin datos sensibles.
4. Métricas mínimas: latencia de búsqueda y de cobro, cola SUNAT pendiente, errores por endpoint, bloqueos largos en la BD.
5. Alertas simples: cola SUNAT con más de X comprobantes pendientes, diferencia entre `stock_balances` y `lot_stock`, caja abierta de un turno anterior.
6. Plan de rollback por release (migraciones compatibles hacia atrás) y ventana de despliegue fuera del horario de mayor venta.

---

## Orden de adopción sugerido
1. Primero: `inventory-fefo-concurrency`, `money-and-tax-calculation`, `database-migrations-flyway`, `testing-strategy`.
2. Luego: `sales-transaction-flow`, `api-design-conventions`, `security-and-audit`.
3. Al final: `sunat-billing-async` y `resilience-and-operations` (pero decide el modo offline desde el inicio).
