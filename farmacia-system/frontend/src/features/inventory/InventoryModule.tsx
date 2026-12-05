import React, { useCallback, useEffect, useState } from 'react';
import { AlertTriangle, Lock } from 'lucide-react';
import { formatDatePE } from '../../components/ui/DesignSystem';
import { useAppShared } from '../../core/context/AppSharedContext';
import { MdiModuleProps } from '../../core/mdi/types';
import { useMdiWindow } from '../../core/mdi/WindowManagerContext';
import { parseJsonSafe } from '../../core/utils/uuid';
import { Product } from '../../types/pharmacy';

export default function InventoryModule({ windowId, params }: MdiModuleProps) {
  const { warehouseId, currentUser, dataVersion, broadcastDataChange, notify } = useAppShared();
  const { setDirty, setMeta } = useMdiWindow(windowId);

  const [products, setProducts] = useState<Product[]>([]);
  const [adjType, setAdjType] = useState<'IN_08' | 'OUT_09' | 'OPENING_37'>('IN_08');
  const [adjProductId, setAdjProductId] = useState<number>(() => Number(params?.productId || 1));
  const [adjLots, setAdjLots] = useState<any[]>([]);
  const [adjSelectedLotId, setAdjSelectedLotId] = useState<number | null>(null);
  const [adjLotCode, setAdjLotCode] = useState<string>('');
  const [adjExpDate, setAdjExpDate] = useState<string>('');
  const [adjQtyBase, setAdjQtyBase] = useState<string>('');
  const [adjUnitCost, setAdjUnitCost] = useState<string>('');
  const [adjReason, setAdjReason] = useState<string>('');
  const [adjSupervisorPin, setAdjSupervisorPin] = useState<string>('');
  const [hasEdits, setHasEdits] = useState<boolean>(false);

  const loadProductsAndLots = useCallback(async () => {
    try {
      const [pRes, lRes] = await Promise.all([
        fetch(`/api/catalog/products?q=&warehouseId=${warehouseId}`),
        fetch(`/api/inventory/lots?warehouseId=${warehouseId}&productId=${adjProductId}`),
      ]);
      if (pRes.ok) {
        const prodList: Product[] = await pRes.json();
        setProducts(prodList);
        const match = prodList.find((p) => p.id === adjProductId);
        if (match && match.avgCost !== undefined && match.avgCost !== null) {
          setAdjUnitCost((prev) => (hasEdits ? prev : Number(match.avgCost).toFixed(4)));
        }
      }
      if (lRes.ok) {
        const list = await lRes.json();
        setAdjLots(list);
        setAdjSelectedLotId((prev) => {
          if (list.length === 0) return null;
          return list.some((x: any) => x.lot_id === prev) ? prev : list[0].lot_id;
        });
      }
    } catch {
      // ignore
    }
  }, [warehouseId, adjProductId, hasEdits]);

  useEffect(() => {
    loadProductsAndLots();
  }, [loadProductsAndLots, dataVersion]);

  useEffect(() => {
    if (params?.productId) {
      setAdjProductId(Number(params.productId));
    }
  }, [params?.productId]);

  useEffect(() => {
    setDirty(
      hasEdits,
      `Tiene un ajuste de almacén (${adjType}) con cambios pendientes de grabar.`,
    );
    const prodName = products.find((p) => p.id === adjProductId)?.sku || `Prod #${adjProductId}`;
    setMeta({ subtitle: `${adjType} · ${prodName}` });
  }, [hasEdits, adjType, adjProductId, products, setDirty, setMeta]);

  const handleAutoGenerateLot = async () => {
    const res = await fetch(
      `/api/inventory/auto-lot?productId=${adjProductId}&expirationDate=${adjExpDate}`,
    );
    if (res.ok) {
      const data = await res.json();
      setAdjLotCode(data.lotCode);
      setHasEdits(true);
    }
  };

  const handleSaveAdjustment = async (e: React.FormEvent) => {
    e.preventDefault();
    const parsedQty = Number(adjQtyBase);
    if (!Number.isInteger(parsedQty) || parsedQty < 1) {
      notify('err', 'Ingrese una cantidad entera mayor o igual a 1.');
      return;
    }
    if (adjType !== 'OUT_09' && !adjExpDate) {
      notify('err', 'Ingrese la fecha de vencimiento del lote.');
      return;
    }
    if (!adjReason.trim()) {
      notify('err', 'Ingrese el motivo del ajuste.');
      return;
    }
    const parsedCost = Number(adjUnitCost);
    try {
      const res = await fetch('/api/inventory/adjustments', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          warehouseId,
          adjustmentType: adjType,
          reason: adjReason.trim(),
          userId: currentUser?.id ?? 1,
          supervisorPin: adjSupervisorPin,
          items: [
            {
              productId: adjProductId,
              lotId: adjType === 'OUT_09' ? adjSelectedLotId : null,
              lotCode: adjType === 'OUT_09' ? null : adjLotCode,
              expirationDate: adjExpDate,
              quantityBase: parsedQty,
              unitCost: Number.isFinite(parsedCost) && parsedCost >= 0 ? parsedCost : 0,
            },
          ],
        }),
      });
      const data = await parseJsonSafe(res);
      if (res.ok) {
        notify('ok', `Movimiento ${adjType} grabado en Kardex y Lotes correctamente.`);
        setAdjLotCode('');
        setAdjExpDate('');
        setAdjQtyBase('');
        setAdjReason('');
        setAdjSupervisorPin('');
        setHasEdits(false);
        broadcastDataChange();
      } else {
        notify('err', data?.message || data?.detail || 'Error en reajuste');
      }
    } catch {
      notify('err', 'Error de conexión al guardar el reajuste.');
    }
  };

  const selectedAdjLot = adjLots.find((l) => l.lot_id === adjSelectedLotId);
  const parsedAdjQty = Number(adjQtyBase || 0);
  const exceedsAdjLotStock =
    adjType === 'OUT_09' && (!selectedAdjLot || parsedAdjQty > Number(selectedAdjLot.stock_base ?? 0));
  const isMissingRequired =
    !Number.isInteger(parsedAdjQty) ||
    parsedAdjQty < 1 ||
    !adjReason.trim() ||
    (adjType !== 'OUT_09' && !adjExpDate) ||
    (adjType === 'OUT_09' && !adjSupervisorPin.trim());

  return (
    <div className="h-full overflow-y-auto p-3">
      <div className="grid grid-cols-1 lg:grid-cols-12 gap-4">
        <form
          onSubmit={handleSaveAdjustment}
          className="lg:col-span-5 bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl p-4 space-y-3 text-xs shadow-sm"
        >
          <h2 className="text-sm font-bold text-slate-900 dark:text-white border-b border-slate-200 dark:border-slate-700 pb-2">
            Inventario inicial y ajustes de almacén (37 / 08 / 09)
          </h2>

          <div>
            <label htmlFor="inv-adj-type" className="text-slate-700 dark:text-slate-300 font-semibold block mb-1">
              Tipo de Movimiento
            </label>
            <select
              id="inv-adj-type"
              value={adjType}
              onChange={(e) => {
                setAdjType(e.target.value as any);
                setHasEdits(true);
              }}
              className="w-full bg-slate-50 dark:bg-slate-900 border border-slate-300 dark:border-slate-700 rounded-lg px-3 py-2 text-slate-900 dark:text-white font-bold"
            >
              <option value="IN_08">REAJUSTE DE INGRESO (08) — Incrementa Lote</option>
              <option value="OUT_09">REAJUSTE DE SALIDA (09) — Valida Saldo y Descuenta Lote</option>
              <option value="OPENING_37">APERTURA DE INVENTARIO (37) — Carga Inicial</option>
            </select>
          </div>

          <div>
            <label htmlFor="inv-adj-product" className="text-slate-700 dark:text-slate-300 font-semibold block mb-1">
              Medicamento
            </label>
            <select
              id="inv-adj-product"
              value={adjProductId}
              onChange={(e) => {
                setAdjProductId(Number(e.target.value));
                setHasEdits(true);
              }}
              className="w-full bg-slate-50 dark:bg-slate-900 border border-slate-300 dark:border-slate-700 rounded-lg px-3 py-2 text-slate-900 dark:text-white font-medium"
            >
              {products.map((p) => (
                <option key={p.id} value={p.id}>
                  {p.sku} — {p.name} (Stock actual: {p.stockBase} {p.baseUnitCode})
                </option>
              ))}
            </select>
          </div>

          {adjType === 'OUT_09' ? (
            <div>
              <label className="text-amber-800 dark:text-amber-300 font-bold block mb-1">
                Seleccionar Lote Existente (Fecha Venc. | Lote | Saldo Disponible)
              </label>
              <select
                value={adjSelectedLotId || ''}
                onChange={(e) => {
                  setAdjSelectedLotId(Number(e.target.value));
                  setHasEdits(true);
                }}
                className="w-full bg-amber-50 dark:bg-slate-900 border border-amber-400 dark:border-amber-600 rounded-lg px-3 py-2 text-slate-900 dark:text-amber-200 font-mono"
              >
                {adjLots.map((l) => (
                  <option key={l.lot_id} value={l.lot_id}>
                    Venc: {formatDatePE(l.expiration_date)} | Lote: {l.lot_code} | Stock: {l.stock_base} und
                  </option>
                ))}
              </select>
            </div>
          ) : (
            <div className="grid grid-cols-2 gap-2">
              <div>
                <label htmlFor="inv-exp-date" className="text-slate-700 dark:text-slate-300 font-semibold block mb-1">
                  Fecha de Vencimiento *
                </label>
                <input
                  id="inv-exp-date"
                  type="date"
                  required
                  value={adjExpDate}
                  onChange={(e) => {
                    setAdjExpDate(e.target.value);
                    setHasEdits(true);
                  }}
                  className="w-full bg-slate-50 dark:bg-slate-900 border border-slate-300 dark:border-slate-700 rounded-lg px-2.5 py-1.5 text-slate-900 dark:text-white"
                />
              </div>
              <div>
                <label htmlFor="inv-lot-code" className="text-slate-700 dark:text-slate-300 font-semibold block mb-1">
                  Lote (o vacío para SL-ddMMyy)
                </label>
                <div className="flex gap-1">
                  <input
                    id="inv-lot-code"
                    type="text"
                    value={adjLotCode}
                    onChange={(e) => {
                      setAdjLotCode(e.target.value);
                      setHasEdits(true);
                    }}
                    placeholder="Ej. L2028-01"
                    className="w-full bg-slate-50 dark:bg-slate-900 border border-slate-300 dark:border-slate-700 rounded-lg px-2.5 py-1.5 text-slate-900 dark:text-white font-mono"
                  />
                  <button
                    type="button"
                    onClick={handleAutoGenerateLot}
                    className="px-2.5 bg-brand-50 hover:bg-brand-100 dark:bg-slate-700 text-brand-700 dark:text-brand-200 border border-brand-200 dark:border-slate-600 rounded-lg font-bold shrink-0"
                  >
                    Auto SL
                  </button>
                </div>
              </div>
            </div>
          )}

          <div className={`grid ${adjType === 'OUT_09' ? 'grid-cols-2' : 'grid-cols-3'} gap-2`}>
            <div>
              <label htmlFor="inv-qty-base" className="text-slate-700 dark:text-slate-300 font-semibold block mb-1">
                Cantidad (en Unidad Base) *
              </label>
              <input
                id="inv-qty-base"
                type="number"
                min={1}
                required
                placeholder="Ej. 10"
                value={adjQtyBase}
                onChange={(e) => {
                  setAdjQtyBase(e.target.value);
                  setHasEdits(true);
                }}
                className="w-full bg-slate-50 dark:bg-slate-900 border border-slate-300 dark:border-slate-700 rounded-lg px-3 py-1.5 text-right text-slate-900 dark:text-white font-bold tabular-nums"
              />
            </div>
            {adjType !== 'OUT_09' && (
              <div>
                <label htmlFor="inv-unit-cost" className="text-slate-700 dark:text-slate-300 font-semibold block mb-1">
                  Costo Unit. (S/)
                </label>
                <input
                  id="inv-unit-cost"
                  type="number"
                  min={0}
                  step="0.0001"
                  placeholder="Ej. 0.5000"
                  value={adjUnitCost}
                  onChange={(e) => {
                    setAdjUnitCost(e.target.value);
                    setHasEdits(true);
                  }}
                  className="w-full bg-slate-50 dark:bg-slate-900 border border-slate-300 dark:border-slate-700 rounded-lg px-3 py-1.5 text-right text-slate-900 dark:text-white font-bold tabular-nums"
                />
              </div>
            )}
            <div>
              <label htmlFor="inv-reason" className="text-slate-700 dark:text-slate-300 font-semibold block mb-1">
                Motivo Obligatorio *
              </label>
              <input
                id="inv-reason"
                type="text"
                required
                placeholder="Ej. Reajuste de inventario físico"
                value={adjReason}
                onChange={(e) => {
                  setAdjReason(e.target.value);
                  setHasEdits(true);
                }}
                className="w-full bg-slate-50 dark:bg-slate-900 border border-slate-300 dark:border-slate-700 rounded-lg px-3 py-1.5 text-slate-900 dark:text-white"
              />
            </div>
          </div>

          {adjType === 'OUT_09' && (
            <div>
              <label htmlFor="inv-sup-pin" className="text-slate-700 dark:text-slate-300 font-bold flex items-center gap-1 mb-1">
                <Lock className="w-3.5 h-3.5 text-brand-600" />
                PIN de Autorización Q.F. / Supervisor (Obligatorio para Ajuste a la Baja) *
              </label>
              <input
                id="inv-sup-pin"
                type="password"
                required
                value={adjSupervisorPin}
                onChange={(e) => {
                  setAdjSupervisorPin(e.target.value);
                  setHasEdits(true);
                }}
                placeholder="PIN de supervisor"
                className="w-full bg-slate-50 dark:bg-slate-900 border border-slate-300 dark:border-slate-700 rounded-lg px-3 py-1.5 text-slate-900 dark:text-white font-mono"
              />
            </div>
          )}

          {exceedsAdjLotStock && (
            <div
              role="alert"
              className="p-2.5 rounded-lg bg-red-50 dark:bg-red-950/80 border border-red-300 dark:border-red-700 text-red-800 dark:text-red-200 flex items-center gap-2 font-semibold"
            >
              <AlertTriangle className="w-4 h-4 text-red-600 shrink-0" />
              <span>
                Stock insuficiente en lote {selectedAdjLot?.lot_code || 'seleccionado'}: quedan{' '}
                <b>{selectedAdjLot?.stock_base ?? 0}</b> unidades disponibles (solicitado: {adjQtyBase}).
              </span>
            </div>
          )}

          <button
            type="submit"
            disabled={exceedsAdjLotStock || isMissingRequired}
            className={`w-full py-2.5 rounded-lg font-bold shadow-sm transition-colors ${
              exceedsAdjLotStock || isMissingRequired
                ? 'bg-slate-200 text-slate-500 dark:bg-slate-700 dark:text-slate-400 cursor-not-allowed'
                : 'bg-brand-600 hover:bg-brand-700 text-white'
            }`}
          >
            {exceedsAdjLotStock
              ? 'Bloqueado: Cantidad Excede Saldo del Lote'
              : 'Confirmar y Grabar en Kardex Inmutable'}
          </button>
        </form>

        <div className="lg:col-span-7 bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl p-4 shadow-sm">
          <h3 className="text-sm font-bold text-slate-900 dark:text-white mb-3">
            Lotes del Producto Seleccionado (Orden FEFO)
          </h3>
          <table className="w-full text-left text-xs border-collapse">
            <thead>
              <tr className="border-b border-slate-200 dark:border-slate-700 text-slate-500 dark:text-slate-400">
                <th className="py-2 px-2">Código Lote</th>
                <th className="py-2 px-2">Fecha Venc.</th>
                <th className="py-2 px-2">Fecha Ingreso</th>
                <th className="py-2 px-2 text-right">Stock Inicial</th>
                <th className="py-2 px-2 text-right">Stock Actual</th>
                <th className="py-2 px-2">Estado</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-200 dark:divide-slate-700">
              {adjLots.map((l) => (
                <tr key={l.lot_id}>
                  <td className="py-2 px-2 font-mono font-bold text-slate-900 dark:text-white">
                    {l.lot_code}{' '}
                    {l.is_auto_generated && (
                      <span className="text-[10px] px-1 py-0.5 rounded bg-brand-50 text-brand-700 border border-brand-200">
                        AUTO
                      </span>
                    )}
                  </td>
                  <td className="py-2 px-2 tabular-nums">{formatDatePE(l.expiration_date)}</td>
                  <td className="py-2 px-2 text-slate-500 tabular-nums">{formatDatePE(l.entry_date)}</td>
                  <td className="py-2 px-2 text-right tabular-nums">{l.stock_initial}</td>
                  <td className="py-2 px-2 text-right font-bold text-emerald-700 dark:text-emerald-400 tabular-nums">
                    {l.stock_base}
                  </td>
                  <td className="py-2 px-2 font-semibold">{l.status}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </div>
    </div>
  );
}
