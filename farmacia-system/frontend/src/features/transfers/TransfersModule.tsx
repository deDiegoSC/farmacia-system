import React, { useCallback, useEffect, useState } from 'react';
import { AlertTriangle, ArrowLeftRight, CheckCircle2, Lock, XCircle } from 'lucide-react';
import { formatDatePE, Modal } from '../../components/ui/DesignSystem';
import { useAppShared } from '../../core/context/AppSharedContext';
import { MdiModuleProps } from '../../core/mdi/types';
import { useMdiWindow } from '../../core/mdi/WindowManagerContext';
import { Product } from '../../types/pharmacy';

export default function TransfersModule({ windowId }: MdiModuleProps) {
  const { warehouseId, currentUser, masters, dataVersion, broadcastDataChange, notify } = useAppShared();
  const { setDirty, setMeta } = useMdiWindow(windowId);

  const [sourceWhId, setSourceWhId] = useState<number>(warehouseId);
  const [targetWhId, setTargetWhId] = useState<number>(2);
  const [products, setProducts] = useState<Product[]>([]);
  const [selectedProdId, setSelectedProdId] = useState<number>(1);
  const [sourceLots, setSourceLots] = useState<any[]>([]);
  const [selectedLotId, setSelectedLotId] = useState<number | null>(null);
  const [qtyBase, setQtyBase] = useState<number>(10);
  const [remissionGuide, setRemissionGuide] = useState<string>('');
  const [autoReceive, setAutoReceive] = useState<boolean>(true);
  const [transfers, setTransfers] = useState<any[]>([]);
  const [hasEdits, setHasEdits] = useState<boolean>(false);

  // Modal cancelar envio con PIN
  const [cancelTransferId, setCancelTransferId] = useState<number | null>(null);
  const [cancelPin, setCancelPin] = useState<string>('');

  useEffect(() => {
    if (masters.warehouses?.length > 1) {
      const other = masters.warehouses.find((w: any) => w.id !== sourceWhId);
      if (other && targetWhId === sourceWhId) {
        setTargetWhId(other.id);
      }
    }
  }, [masters.warehouses, sourceWhId, targetWhId]);

  const loadData = useCallback(async () => {
    try {
      const [pRes, lRes, tRes] = await Promise.all([
        fetch(`/api/catalog/products?q=&warehouseId=${sourceWhId}`),
        fetch(`/api/inventory/lots?warehouseId=${sourceWhId}&productId=${selectedProdId}`),
        fetch('/api/inventory/transfers'),
      ]);
      if (pRes.ok) setProducts(await pRes.json());
      if (lRes.ok) {
        const list = (await lRes.json()).filter((l: any) => l.stock_base > 0);
        setSourceLots(list);
        if (list.length > 0 && !list.some((x: any) => x.lot_id === selectedLotId)) {
          setSelectedLotId(list[0].lot_id);
        } else if (list.length === 0) {
          setSelectedLotId(null);
        }
      }
      if (tRes.ok) setTransfers(await tRes.json());
    } catch {
      // ignore
    }
  }, [sourceWhId, selectedProdId, selectedLotId]);

  useEffect(() => {
    loadData();
  }, [loadData, dataVersion]);

  useEffect(() => {
    const srcCode = masters.warehouses?.find((w: any) => w.id === sourceWhId)?.code || `#${sourceWhId}`;
    const tgtCode = masters.warehouses?.find((w: any) => w.id === targetWhId)?.code || `#${targetWhId}`;
    setMeta({ subtitle: `${srcCode} → ${tgtCode}` });
    setDirty(hasEdits, `Tiene una transferencia (${srcCode} → ${tgtCode}) sin enviar.`);
  }, [hasEdits, sourceWhId, targetWhId, masters.warehouses, setDirty, setMeta]);

  const selectedLot = sourceLots.find((l) => l.lot_id === selectedLotId);
  const sameWarehouse = sourceWhId === targetWhId;
  const exceedsStock = !selectedLot || qtyBase <= 0 || qtyBase > Number(selectedLot.stock_base ?? 0);

  const handleSubmitTransfer = async (e: React.FormEvent) => {
    e.preventDefault();
    if (sameWarehouse) {
      notify('err', 'El almacén de origen y destino deben ser distintos.');
      return;
    }
    if (!selectedLotId) {
      notify('err', 'Seleccione un lote con stock disponible en el almacén origen.');
      return;
    }
    const res = await fetch('/api/inventory/transfers', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        sourceWarehouseId: sourceWhId,
        targetWarehouseId: targetWhId,
        remissionGuideNumber: remissionGuide.trim() || null,
        autoReceive,
        userId: currentUser?.id ?? 1,
        items: [{ productId: selectedProdId, lotId: selectedLotId, quantityBase: qtyBase }],
      }),
    });
    const data = await res.json();
    if (res.ok) {
      notify(
        'ok',
        `Transferencia ${data.documentNumber} ${data.status === 'RECEIVED' ? 'recibida en destino' : 'enviada (en tránsito)'}.`,
      );
      setHasEdits(false);
      setRemissionGuide('');
      broadcastDataChange();
    } else {
      notify('err', data.message || 'Error al registrar transferencia');
    }
  };

  const handleReceive = async (transferId: number) => {
    const res = await fetch(`/api/inventory/transfers/${transferId}/receive`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ userId: currentUser?.id ?? 1 }),
    });
    const data = await res.json();
    if (res.ok) {
      notify('ok', `Transferencia ${data.documentNumber} recepcionada en almacén destino.`);
      broadcastDataChange();
    } else {
      notify('err', data.message || 'No se pudo recepcionar la transferencia');
    }
  };

  const handleConfirmCancel = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!cancelTransferId) return;
    const res = await fetch(`/api/inventory/transfers/${cancelTransferId}/cancel`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ userId: currentUser?.id ?? 1, supervisorPin: cancelPin.trim() }),
    });
    const data = await res.json();
    if (res.ok) {
      notify('ok', `Transferencia #${cancelTransferId} cancelada; lote devuelto al almacén origen.`);
      setCancelTransferId(null);
      setCancelPin('');
      broadcastDataChange();
    } else {
      notify('err', data.message || 'No se pudo cancelar la transferencia');
    }
  };

  return (
    <div className="h-full overflow-y-auto p-3">
      <div className="grid grid-cols-1 lg:grid-cols-12 gap-4 text-xs">
        <form
          onSubmit={handleSubmitTransfer}
          className="lg:col-span-5 bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl p-4 space-y-3 shadow-sm"
        >
          <h2 className="text-sm font-bold text-slate-900 dark:text-white border-b border-slate-200 dark:border-slate-700 pb-2 flex items-center gap-2">
            <ArrowLeftRight className="w-4 h-4 text-brand-600" />
            Transferencia de Lotes entre Almacenes (Mantiene mismo Lote y Venc.)
          </h2>

          <div className="grid grid-cols-2 gap-2">
            <div>
              <label className="text-slate-700 dark:text-slate-300 font-semibold block mb-1">
                Almacén Origen
              </label>
              <select
                value={sourceWhId}
                onChange={(e) => {
                  setSourceWhId(Number(e.target.value));
                  setHasEdits(true);
                }}
                className="w-full bg-slate-50 dark:bg-slate-900 border border-slate-300 dark:border-slate-700 rounded-lg px-2.5 py-1.5 font-semibold"
              >
                {masters.warehouses?.map((w: any) => (
                  <option key={w.id} value={w.id}>
                    {w.code} — {w.name}
                  </option>
                ))}
              </select>
            </div>
            <div>
              <label className="text-slate-700 dark:text-slate-300 font-semibold block mb-1">
                Almacén Destino
              </label>
              <select
                value={targetWhId}
                onChange={(e) => {
                  setTargetWhId(Number(e.target.value));
                  setHasEdits(true);
                }}
                className="w-full bg-slate-50 dark:bg-slate-900 border border-slate-300 dark:border-slate-700 rounded-lg px-2.5 py-1.5 font-semibold"
              >
                {masters.warehouses?.map((w: any) => (
                  <option key={w.id} value={w.id}>
                    {w.code} — {w.name}
                  </option>
                ))}
              </select>
            </div>
          </div>

          {sameWarehouse && (
            <div className="p-2 rounded-lg bg-red-50 dark:bg-red-950/70 border border-red-300 text-red-800 dark:text-red-200 font-semibold">
              Seleccione un almacén de destino diferente al de origen.
            </div>
          )}

          <div>
            <label className="text-slate-700 dark:text-slate-300 font-semibold block mb-1">
              Medicamento a Trasladar
            </label>
            <select
              value={selectedProdId}
              onChange={(e) => {
                setSelectedProdId(Number(e.target.value));
                setHasEdits(true);
              }}
              className="w-full bg-slate-50 dark:bg-slate-900 border border-slate-300 dark:border-slate-700 rounded-lg px-2.5 py-1.5"
            >
              {products.map((p) => (
                <option key={p.id} value={p.id}>
                  {p.sku} — {p.name} (Origen: {p.stockBase} {p.baseUnitCode})
                </option>
              ))}
            </select>
          </div>

          <div>
            <label className="text-amber-800 dark:text-amber-300 font-bold block mb-1">
              Lote en Origen (Fecha Venc. | Lote | Saldo Disponible)
            </label>
            <select
              value={selectedLotId || ''}
              onChange={(e) => {
                setSelectedLotId(Number(e.target.value));
                setHasEdits(true);
              }}
              className="w-full bg-amber-50 dark:bg-slate-900 border border-amber-400 dark:border-amber-600 rounded-lg px-2.5 py-2 font-mono"
            >
              {sourceLots.length === 0 ? (
                <option value="">Sin lotes con stock en este almacén</option>
              ) : (
                sourceLots.map((l) => (
                  <option key={l.lot_id} value={l.lot_id}>
                    Venc: {formatDatePE(l.expiration_date)} | Lote: {l.lot_code} | Saldo: {l.stock_base} und
                  </option>
                ))
              )}
            </select>
          </div>

          <div className="grid grid-cols-2 gap-2">
            <div>
              <label className="text-slate-700 dark:text-slate-300 font-semibold block mb-1">
                Cantidad Base a Transferir
              </label>
              <input
                type="number"
                min={1}
                value={qtyBase}
                onChange={(e) => {
                  setQtyBase(Number(e.target.value));
                  setHasEdits(true);
                }}
                className="w-full bg-slate-50 dark:bg-slate-900 border border-slate-300 dark:border-slate-700 rounded-lg px-2.5 py-1.5 text-right font-bold tabular-nums"
              />
            </div>
            <div>
              <label className="text-slate-700 dark:text-slate-300 font-semibold block mb-1">
                N° Guía Remisión (Opcional)
              </label>
              <input
                type="text"
                value={remissionGuide}
                onChange={(e) => {
                  setRemissionGuide(e.target.value);
                  setHasEdits(true);
                }}
                placeholder="Ej. T001-00012"
                className="w-full bg-slate-50 dark:bg-slate-900 border border-slate-300 dark:border-slate-700 rounded-lg px-2.5 py-1.5 font-mono uppercase"
              />
            </div>
          </div>

          <label className="flex items-center gap-2 p-2.5 rounded-lg bg-slate-50 dark:bg-slate-900 border border-slate-200 dark:border-slate-700 font-semibold cursor-pointer">
            <input
              type="checkbox"
              checked={autoReceive}
              onChange={(e) => setAutoReceive(e.target.checked)}
            />
            <span>Recepción inmediata en destino (mismo local / sin tránsito)</span>
          </label>

          {exceedsStock && selectedLot && (
            <div
              role="alert"
              className="p-2.5 rounded-lg bg-red-50 dark:bg-red-950/80 border border-red-300 text-red-800 dark:text-red-200 flex items-center gap-2 font-semibold"
            >
              <AlertTriangle className="w-4 h-4 shrink-0" />
              <span>
                Stock insuficiente en lote {selectedLot.lot_code}: quedan <b>{selectedLot.stock_base}</b> und.
              </span>
            </div>
          )}

          <button
            type="submit"
            disabled={sameWarehouse || exceedsStock}
            className={`w-full py-2.5 rounded-lg font-bold shadow-sm ${
              sameWarehouse || exceedsStock
                ? 'bg-slate-200 text-slate-500 dark:bg-slate-700 dark:text-slate-400 cursor-not-allowed'
                : 'bg-brand-600 hover:bg-brand-700 text-white'
            }`}
          >
            {autoReceive ? 'Transferir y Recepcionar Lote Ahora' : 'Enviar Transferencia (En Tránsito)'}
          </button>
        </form>

        <div className="lg:col-span-7 bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl p-4 shadow-sm overflow-x-auto">
          <h3 className="text-sm font-bold text-slate-900 dark:text-white mb-3">
            Historial de Transferencias entre Almacenes
          </h3>
          {transfers.length === 0 ? (
            <p className="text-xs text-slate-500 py-8 text-center">
              Aún no se han registrado transferencias entre almacenes.
            </p>
          ) : (
            <table className="w-full text-left border-collapse">
              <thead>
                <tr className="border-b border-slate-200 dark:border-slate-700 text-slate-500">
                  <th className="py-2 px-2">N° / Fecha</th>
                  <th className="py-2 px-2">Origen → Destino</th>
                  <th className="py-2 px-2">Detalle Lotes</th>
                  <th className="py-2 px-2">Estado</th>
                  <th className="py-2 px-2 text-right">Acciones</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-200 dark:divide-slate-700">
                {transfers.map((t) => (
                  <tr key={t.id}>
                    <td className="py-2 px-2">
                      <div className="font-mono font-bold text-slate-900 dark:text-white">
                        TRF-{String(t.id).padStart(6, '0')}
                      </div>
                      <div className="text-[10px] text-slate-500 tabular-nums">
                        {new Date(t.created_at).toLocaleString('es-PE')}
                      </div>
                    </td>
                    <td className="py-2 px-2 font-semibold">
                      {t.source_code} → {t.target_code}
                      {t.remission_guide_number && (
                        <div className="text-[10px] font-mono text-slate-500">
                          GRE: {t.remission_guide_number}
                        </div>
                      )}
                    </td>
                    <td className="py-2 px-2 font-mono text-[11px]">{t.items_summary}</td>
                    <td className="py-2 px-2">
                      <span
                        className={`px-2 py-0.5 rounded font-bold text-[10px] border ${
                          t.status === 'RECEIVED'
                            ? 'bg-emerald-50 text-emerald-800 border-emerald-300 dark:bg-emerald-950 dark:text-emerald-200'
                            : t.status === 'SENT'
                              ? 'bg-amber-50 text-amber-800 border-amber-300 dark:bg-amber-950 dark:text-amber-200'
                              : 'bg-red-50 text-red-800 border-red-300 dark:bg-red-950 dark:text-red-200'
                        }`}
                      >
                        {t.status}
                      </span>
                    </td>
                    <td className="py-2 px-2 text-right">
                      {t.status === 'SENT' && (
                        <div className="inline-flex gap-1">
                          <button
                            type="button"
                            onClick={() => handleReceive(t.id)}
                            className="px-2 py-1 rounded bg-emerald-700 hover:bg-emerald-800 text-white font-bold inline-flex items-center gap-1"
                          >
                            <CheckCircle2 className="w-3 h-3" /> Recibir
                          </button>
                          <button
                            type="button"
                            onClick={() => {
                              setCancelTransferId(t.id);
                              setCancelPin('');
                            }}
                            className="px-2 py-1 rounded bg-red-50 hover:bg-red-100 text-red-700 border border-red-300 font-bold inline-flex items-center gap-1"
                          >
                            <XCircle className="w-3 h-3" /> Cancelar
                          </button>
                        </div>
                      )}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </div>
      </div>

      <Modal
        open={cancelTransferId !== null}
        title="Cancelar Transferencia en Tránsito"
        subtitle={`Transferencia #${cancelTransferId} — El lote retornará al almacén origen`}
        onClose={() => setCancelTransferId(null)}
      >
        <form onSubmit={handleConfirmCancel} className="space-y-3 text-xs">
          <div>
            <label className="text-slate-700 dark:text-slate-300 font-bold flex items-center gap-1 mb-1">
              <Lock className="w-3.5 h-3.5 text-brand-600" />
              PIN de Supervisor / Q.F. *
            </label>
            <input
              type="password"
              required
              autoFocus
              value={cancelPin}
              onChange={(e) => setCancelPin(e.target.value)}
              placeholder="PIN de supervisor"
              className="w-full bg-slate-50 dark:bg-slate-900 border border-slate-300 dark:border-slate-700 rounded-lg px-3 py-2 font-mono"
            />
          </div>
          <div className="flex justify-end gap-2 pt-2 border-t border-slate-200 dark:border-slate-700">
            <button
              type="button"
              onClick={() => setCancelTransferId(null)}
              className="px-3 py-1.5 rounded-lg border border-slate-300 font-semibold"
            >
              Volver
            </button>
            <button
              type="submit"
              className="px-4 py-1.5 rounded-lg bg-red-600 hover:bg-red-700 text-white font-bold"
            >
              Confirmar Cancelación
            </button>
          </div>
        </form>
      </Modal>
    </div>
  );
}
