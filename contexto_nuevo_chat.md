# Contexto del proyecto: SOSCLI NET® (EPPS Del Pilar) / SOSFAR NET® (FARMADT) / Tacna Express

> Pega este documento al inicio de un chat nuevo para retomar el trabajo.

## 1. Stack y convenciones
- **Lenguaje:** Visual Basic 6.0 SP6 + ADO 2.x
- **BD:** SQL Server 2000 (sin `TRY/CATCH`, sin `MERGE`, sin `ROW_NUMBER`; evitar alias complejos en `ORDER BY`; respetar límite de 25 continuaciones `_` en VB6; usar `sysobjects`/`sysindexes`/`syscolumns` para metadatos).
- **Fechas hacia SQL Server:** enviar siempre en formato `'yyyymmdd'`. Para validar `varchar` `dd/mm/yyyy` en SQL Server 2000 sin que `ISDATE()` falle en días > 12 (por sesión `mdy`), usar `LIKE '[0-3][0-9]/[0-1][0-9]/[0-9][0-9][0-9][0-9]'` antes de `CONVERT(DATETIME, col, 103)`.
- **Conexión global:** `CN` / `cn` (ADODB.Connection)
- **Módulo global:** `MODUPSW.bas`
- **Grillas:** MSFlexGrid / MSHFlexGrid (`grid`, `gridprint`, `gridLote`) y DataGrid (`dgpro` / `dgPro`)
- **Idioma de respuesta:** español. Código listo para copiar y pegar en VB6.
- **Workspace:** `g:\DIEGOGO`
  - `contexto_nuevo_chat.md`: este archivo de contexto
  - `Registro_Modificaciones_Lotes_FEFO.xlsx`: historial cronológico de cambios (3 hojas)
  - `fomventa.txt`, `fomventa_backup.txt`, `fomfact.txt`, `frmSeleccionaLote.frm`: respaldos/referencias previas

---

## 2. Motor estándar de Lotes y Vencimientos (FEFO) en `MODUPSW.bas`

### 2.1 Tablas involucradas
| Tabla | Uso |
|---|---|
| `LOTECAB` | Cabecera de lote (`idLote`, `codt`, `stock`, `stock_inicial`, `lote`, `fec_ing`, `fec_ven`, `user_add`, `user_update`, `created_at`, y `cod_alm` en FARMADT) |
| `FMOVIMIEFECHAVEN` | Auditoría de movimientos (`doc1`, `codt`, `fecha_vec`, `Fecha_ing`, `usuario`, `Inventario`, `Lote`, `Tipo`, `IdLote`, `created_at`) |
| `FMOVIMIE` | Detalle de movimientos; columnas `LOTE`, `FEC_VENC` (1ra fecha FEFO) y `LOTESDET` (`LOTE:CANT:FVEN:FING\|...`) |
| `FMST<aa>` / `FMST<aa>_002_<sede>` | Stock mensual (`IN00`…`IN12`, `SL01`…`SL12`) |
| `TEMPORAL` / `TempStockFecVenc` | Tablas temporales para reportes Crystal Reports |

### 2.2 Convención unificada de `FMOVIMIEFECHAVEN.Tipo`
| Operación | `Tipo` en `FMOVIMIEFECHAVEN` | Etiqueta en Kardex | `LEFT(Tipo, 3)` |
|---|---|---|---|
| Compra (`02`) / Guía (`07`) | `INGRESO (02)` / `INGRESO (07)` | `Compra(02)` | `ING` |
| Apertura (`37`) | `INGRESO (37)` | `Apertura(37)` | `ING` |
| Reajuste Ingreso (`08`) | `INGRESO (08)` | `Reaj.Ing(08)` | `ING` |
| Reajuste Salida (`09`) | `SALIDA (09)` | `Reaj.Sal(09)` | `SAL` |
| Venta firme (`35`) | `SALIDA` | `Venta(35)` | `SAL` |
| Venta en edición (`frmfarmp`) | `SALIDA (M)` / `ENTRADA (M)` | Filtra `(M)`, muestra último `SALIDA (M)` si falta facturar | `SAL` |

### 2.3 Funciones estándar en `MODUPSW.bas`
- `AddNewLoteFMOVIMEFECHAVEN`, `NewLoteCab`, `UpdateLoteCab` (con `esAjusteIngreso`), `needLoteCab`
- `GenerarLoteAutomatico(codt, fecVen, [lotesEnGrilla])`: genera `SL-ddmmaa` (y correlativo `-2`, `-3` si ya existe en grilla o `LOTECAB`) para farmacias donde no digitan lote.
- `AsignarLotesFEFO(..., [strDetallePrevio])` + `ObtenerCantLoteDeDetalle`: orden FEFO (`fec_ven ASC, idLote ASC`); soporta cálculo virtual en memoria sin filtrar `stock > 0` en el `WHERE`.
- `ProcesarSalidaLotesGrilla`: re-evalúa FEFO al grabar, respeta `FlagLoteModificable`, actualiza `LOTE`, `FEC_VENC` y `LOTESDET` en `FMOVIMIE`.
- `RetornarLotesItem`: devuelve cada lote según `LOTESDET` (6to parámetro) o respaldo visual.
- `FecVenDesdeDetalle` y `LoteVisDesdeDetalle`: reconstruyen todos los lotes y fechas desde `LOTESDET`.

---

## 3. Trabajo más reciente: FARMADT (`SOSFAR NET®` / `SOSCLINET_DT` / BD `SOSFAR9005`)

### 3.1 Módulos de Almacén y Kardex ya integrados
- **Compras (`newmovfarcompras`, `idem = 02`/`07`):** suma `cant + boni` en `LOTECAB` (`INGRESO (02)`/`INGRESO (07)`) leyendo `fec_venci` (col `16`) y `lote` (col `18`) de la grilla. En `E = "2"` (modificar) y `txtdelete` (eliminar) consulta `FMOVIMIE` antes de modificar/borrar, revierte `LOTECAB` y limpia `FMOVIMIEFECHAVEN`.
- **Apertura de Inventario (`newmovfarinve`, `idem = 37`):** usa `INGRESO (37)`, corrige el bug que duplicaba ítems `E = "0"`, revierte lotes en `E = "2"` y `txtdelete`.
- **Reajustes (`frmReajusteIS` + `frmlireajuste`):** `INGRESO (08)` / `SALIDA (09)`, `RetornaStockAlmacen` revierte `LOTECAB` y limpia `FMOVIMIEFECHAVEN`; `frmlireajuste` usa `cboFecVen` (`Fecha | Lote`) sincronizado con `mskfecven` oculto (`Left = -5000`, `TabStop = False`) y `txtlote`.
- **`FrmKarfecvenci` (`cmdproceso1` y `grabagrilla`):** modos FEFO/FIFO, `chkMovimientos`, `chkMostrarTodos`, soporte de `CHARINDEX('(37)')` / `'(08)'` / `'(09)'` en Modo 1 y Modo 2; `grabagrilla()` usa `'yyyymmdd'` y `Left$` para evitar truncamiento en `TEMPORAL`.
- **Reporte `Producto / Stock / Fecha de Vencimiento` (`TempStockFecVenc`):**
  - `ALTER TABLE TempStockFecVenc` (`LOTE`, `stock_ini`).
  - `Procesar()` usa `LIKE '[0-3][0-9]/[0-1][0-9]/[0-9][0-9][0-9][0-9]'` + `CONVERT(DATETIME, L.fec_ven, 103)`, `chkTodos` y panel desplegable `chkLaboratorio` / `fraLaboratorio` (`txtcodproveedor` $\rightarrow$ `M.CODL`, `txtnombprove`, forzando `Enabled = True` y `ZOrder 0`).

### 3.2 Sistema de Pedidos (`IDEM = 12`) y Ventas (`fomventa`) en FARMADT
- **Pedidos (`btnGuardar_Click` / `GuardaFMOVIMIE`):** se decidió **no** descontar lotes al crear el pedido; solo al cobrar en `fomventa`.
- **`frmliPedidos.Buscar()`:** corregido `F.DESCP LIKE '%...%'` y carga de `dgPro` mediante `ADODB.Recordset` (`adUseClient`) en lugar de `dgPro.DataSource.EOF`.
- **`CargarPedido` y `BuscarPedido`:** corregido `rsDetalles.RecordCount = -1` usando `ReDim Preserve` dinámico; `BuscarPedido` ahora muestra errores en `ADD:`.
- **`ObtenerPropiedadesPedido()`:**
  - Corregido `cost`: toma precio base sin IGV (`Item.prevta` / `Item.prepub` / `xProducto.contado` / `xProducto.P_UNI`) y aplica `* (1 + Val(txtIGV) / 100)` cuando `Val(xProducto.IGV) <> 0`.
  - Se agregó `CARGAINICIOGRILLA` + `cmditemsI_Click` al final del bucle para poblar `gridprint` y totales.
- **`fomventa` con FEFO:** columnas `20` (`Lote`), `21` (`Fec.Venc`) y `22` (`LOTESDET` oculta) en `configurar_grd`, `cmdAdd_Click`, `ObtenerPropiedadesPedido` y descuento en `savefarm` (`E = "3"`, `E = "2"`, `txtdelete`, con `FlagLoteModificable = False` y `IDEM = o = "35"`).

### 3.3 Base de Datos FARMADT (`SOSFAR9005`)
- Se detectó que las 7 tablas principales tenían **0 índices**; se creó script integral ordenado (tablas `FMOVIMIEFECHAVEN`, `LOTECAB`, `TablaPruebaFechas`; `ALTER TABLE` en `FMOVIMIE`, `TEMPORAL`, `TempStockFecVenc`, `tmppsico`, `FMST2026`; vistas `VGRILLAFECV35` y `VKDXFVALORADO` excluyendo `IDEM = 12`; índices en `FMOVIMIE`, `FMST2026`, `LOTECAB`, `FMOVIMIEFECHAVEN`, `FCABECER`, `TEMPORAL`, `LABORATORIOS`, `FPRIACT`, `FACCTERAP`; y `UPDATE STATISTICS ... WITH FULLSCAN`).

### 3.4 Pendientes en FARMADT
- [ ] Ejecutar migración de stock histórico (`FMST2026`/`VFECVENCIMIENTO` $\rightarrow$ `LOTECAB` y `FMOVIMIEFECHAVEN`) cuando decidan pasar a producción.
- [ ] Implementar anulación de compra completa (`cmdeliminar`/`cmdanula`) revirtiendo `LOTECAB` y `FMOVIMIEFECHAVEN`.
- [ ] Agregar validación de stock por lote en `frmlireajuste.ValidaStockReaSal` (para `IdReajuste = "S"`).
- [ ] Revisar si `GuardaFMOVIMIE` (Pedidos) necesita `On Error` + `RollbackTrans` y formato `'yyyymmdd'` en `xPedido.fecha`.
- [ ] Optimizar `LlenaTemporal` (Toma de Inventarios) a un solo `INSERT INTO TEMPORAL ... SELECT ...` cuando se tenga el código de `LLenaTempTomaInventario`.

---

## 4. EPPS Del Pilar (`SOSCLI NET®`) — Estado anterior
- **`fomventa`**, **`forminventario`** (`gridLote`), **`frmfarmp` + `frmlimedic`** (cols 36–38 normal, 38–40 CQ; `mandalineamodificada` en memoria con `strDetallePrevio`; `RetornaStocks` con `LOTESDET`), **`fomfact`** (`DebeAsignarLoteFEFO`, `CargarLoteFilaGrid`, `MueveStockItem`, `SaveCabe`, `QuitarModificableLotesGridPrint` con `Tipo LIKE 'S%(M)%'` y `ChkReimp = 0`), y **`FrmKarfecvenci`** implementados.
- Pendientes Del Pilar: notas de crédito (`07`), pruebas de concurrencia y guías (`91`, `92`, `05`) con `HospitalizacionLiquida = "1"`.
- Otras mejoras previas: auto-refresco en `frmpendientes` con `CHECKSUM_AGG(BINARY_CHECKSUM(...))` cada 10 s; `mnuXmlDoc.Visible = (MODUPSW.USR = "0")`.

---

## 5. Tacna Express (proyecto paralelo)
- `fomventa` con guías nuevas (`MODUPSW.NewGuias`): columnas `TIPO`, `DETALLE`, `GUIA CLIENTE` en `gridprint` (layout normal y `chkGaF` cols 18–20). Corregida suma de totales en `cmdAdd_Click` y revisado `savedoc`.
