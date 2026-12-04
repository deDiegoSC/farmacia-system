import React, { useCallback, useEffect, useState } from 'react';
import { formatDatePE, formatPEN } from '../../components/ui/DesignSystem';
import { useAppShared } from '../../core/context/AppSharedContext';
import { MdiModuleProps } from '../../core/mdi/types';
import { useMdiWindow } from '../../core/mdi/WindowManagerContext';
import { Product } from '../../types/pharmacy';

export default function PurchasesModule({ windowId }: MdiModuleProps) {
  const { warehouseId, masters, dataVersion, broadcastDataChange, notify } = useAppShared();
  const { setDirty, setMeta } = useMdiWindow(windowId);

  const [products, setProducts] = useState<Product[]>([]);
  const [purSupplierId, setPurSupplierId] = useState<number>(1);
  const [purSeries, setPurSeries] = useState<string>('F001');
  const [purNumber, setPurNumber] = useState<string>('0004512');
  const [purProductId, setPurProductId] = useState<number>(1);
  const [purPresentationId, setPurPresentationId] = useState<number>(3);
  const [purLotCode, setPurLotCode] = useState<string>('');
  const [purExpDate, setPurExpDate] = useState<string>('2028-06-30');
  const [purQty, setPurQty] = useState<number>(10);
  const [purBonus, setPurBonus] = useState<number>(2);
  const [purUnitPrice, setPurUnitPrice] = useState<number>(14.5);
  const [purList, setPurList] = useState<any[]>([]);
  const [hasEdits, setHasEdits] = useState<boolean>(false);

  const loadData = useCallback(async () => {
    try {
      const [prodRes, purRes] = await Promise.all([
        fetch(`/api/catalog/products?q=&warehouseId=${warehouseId}`),
        fetch('/api/purchases'),
      ]);
      if (prodRes.ok) setProducts(await prodRes.json());
      if (purRes.ok) setPurList(await purRes.json());
    } catch {
      // ignore
    }
  }, [warehouseId]);

  useEffect(() => {
    loadData();
  }, [loadData, dataVersion]);

  useEffect(() => {
    setDirty(
      hasEdits,
      `Tiene una factura de compra (${purSeries}-${purNumber}) sin registrar en BD.`,
    );
    setMeta({ subtitle: `Doc: ${purSeries}-${purNumber}` });
  }, [hasEdits, purSeries, purNumber, setDirty, setMeta]);

  const handleSavePurchase = async (e: React.FormEvent) => {
    e.preventDefault();
    const res = await fetch('/api/purchases', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        warehouseId,
        supplierId: purSupplierId,
        docType: 'FACTURA',
        series: purSeries,
        number: purNumber,
        issueDate: new Date().toISOString().slice(0, 10),
        currency: 'PEN',
        exchangeRate: 1,
        userId: 1,
        items: [
          {
            productId: purProductId,
            presentationId: purPresentationId,
            lotCode: purLotCode,
            expirationDate: purExpDate,
            quantityPurchased: purQty,
            quantityBonus: purBonus,
            unitPrice: purUnitPrice,
            discount1Pct: 0,
            discount2Pct: 0,
          },
        ],
      }),
    });
    const data = await res.json();
    if (res.ok) {
      notify(
        'ok',
        `Compra ${data.documentNumber} registrada (Compra + Bonificación ingresadas al lote y COSP actualizado).`,
      );
      setHasEdits(false);
      setPurLotCode('');
      broadcastDataChange();
    } else {
      notify('err', data.message || 'Error al registrar compra');
    }
  };

  return (
    <div className="h-full overflow-y-auto p-3">
      <div className="grid grid-cols-1 lg:grid-cols-12 gap-4 text-xs">
        <form
          onSubmit={handleSavePurchase}
          className="lg:col-span-5 bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl p-4 space-y-3 shadow-sm"
        >
          <h2 className="text-sm font-bold text-slate-900 dark:text-white border-b border-slate-200 dark:border-slate-700 pb-2">
            Ingreso de Compra a Droguería (Compra + Bonificación al Lote y Recálculo COSP)
          </h2>

          <div className="grid grid-cols-3 gap-2">
            <div>
              <label className="text-slate-700 dark:text-slate-300 font-semibold block mb-1">Proveedor</label>
              <select
                value={purSupplierId}
                onChange={(e) => {
                  setPurSupplierId(Number(e.target.value));
                  setHasEdits(true);
                }}
                className="w-full bg-slate-50 dark:bg-slate-900 border border-slate-300 dark:border-slate-700 rounded-lg px-2 py-1.5 text-slate-900 dark:text-white"
              >
                {masters.suppliers?.map((s: any) => (
                  <option key={s.id} value={s.id}>
                    {s.business_name}
                  </option>
                ))}
              </select>
            </div>
            <div>
              <label className="text-slate-700 dark:text-slate-300 font-semibold block mb-1">Serie</label>
              <input
                type="text"
                value={purSeries}
                onChange={(e) => {
                  setPurSeries(e.target.value);
                  setHasEdits(true);
                }}
                className="w-full bg-slate-50 dark:bg-slate-900 border border-slate-300 dark:border-slate-700 rounded-lg px-2 py-1.5 text-slate-900 dark:text-white uppercase font-mono"
              />
            </div>
            <div>
              <label className="text-slate-700 dark:text-slate-300 font-semibold block mb-1">Número</label>
              <input
                type="text"
                value={purNumber}
                onChange={(e) => {
                  setPurNumber(e.target.value);
                  setHasEdits(true);
                }}
                className="w-full bg-slate-50 dark:bg-slate-900 border border-slate-300 dark:border-slate-700 rounded-lg px-2 py-1.5 text-slate-900 dark:text-white font-mono"
              />
            </div>
          </div>

          <div>
            <label className="text-slate-700 dark:text-slate-300 font-semibold block mb-1">Medicamento</label>
            <select
              value={purProductId}
              onChange={(e) => {
                const pid = Number(e.target.value);
                setPurProductId(pid);
                setHasEdits(true);
                const found = products.find((p) => p.id === pid);
                if (found && found.presentations.length > 0) {
                  setPurPresentationId(found.presentations[found.presentations.length - 1].id);
                }
              }}
              className="w-full bg-slate-50 dark:bg-slate-900 border border-slate-300 dark:border-slate-700 rounded-lg px-2 py-1.5 text-slate-900 dark:text-white"
            >
              {products.map((p) => (
                <option key={p.id} value={p.id}>
                  {p.name} (COSP actual: S/ {Number(p.avgCost).toFixed(4)})
                </option>
              ))}
            </select>
          </div>

          <div className="grid grid-cols-3 gap-2">
            <div>
              <label className="text-slate-700 dark:text-slate-300 font-semibold block mb-1">
                Presentación Compra
              </label>
              <select
                value={purPresentationId}
                onChange={(e) => {
                  setPurPresentationId(Number(e.target.value));
                  setHasEdits(true);
                }}
                className="w-full bg-slate-50 dark:bg-slate-900 border border-slate-300 dark:border-slate-700 rounded-lg px-2 py-1.5 text-slate-900 dark:text-white"
              >
                {products
                  .find((p) => p.id === purProductId)
                  ?.presentations.map((pr) => (
                    <option key={pr.id} value={pr.id}>
                      {pr.unitCode} (×{pr.factorBase} und)
                    </option>
                  ))}
              </select>
            </div>
            <div>
              <label className="text-slate-700 dark:text-slate-300 font-semibold block mb-1">
                Lote (o vacío Auto)
              </label>
              <input
                type="text"
                value={purLotCode}
                onChange={(e) => {
                  setPurLotCode(e.target.value);
                  setHasEdits(true);
                }}
                placeholder="Auto SL-ddMMyy"
                className="w-full bg-slate-50 dark:bg-slate-900 border border-slate-300 dark:border-slate-700 rounded-lg px-2 py-1.5 text-slate-900 dark:text-white font-mono"
              />
            </div>
            <div>
              <label className="text-slate-700 dark:text-slate-300 font-semibold block mb-1">
                Fecha Vencimiento
              </label>
              <input
                type="date"
                value={purExpDate}
                onChange={(e) => {
                  setPurExpDate(e.target.value);
                  setHasEdits(true);
                }}
                className="w-full bg-slate-50 dark:bg-slate-900 border border-slate-300 dark:border-slate-700 rounded-lg px-2 py-1.5 text-slate-900 dark:text-white"
              />
            </div>
          </div>

          <div className="grid grid-cols-3 gap-2">
            <div>
              <label className="text-slate-700 dark:text-slate-300 font-semibold block mb-1">
                Cant. Comprada
              </label>
              <input
                type="number"
                min={1}
                value={purQty}
                onChange={(e) => {
                  setPurQty(Number(e.target.value));
                  setHasEdits(true);
                }}
                className="w-full bg-slate-50 dark:bg-slate-900 border border-slate-300 dark:border-slate-700 rounded-lg px-2 py-1.5 text-right text-slate-900 dark:text-white font-bold tabular-nums"
              />
            </div>
            <div>
              <label className="text-emerald-700 dark:text-emerald-400 font-bold block mb-1">
                Bonificación (+Gratis)
              </label>
              <input
                type="number"
                min={0}
                value={purBonus}
                onChange={(e) => {
                  setPurBonus(Number(e.target.value));
                  setHasEdits(true);
                }}
                className="w-full bg-emerald-50 dark:bg-slate-900 border border-emerald-400 dark:border-emerald-700 rounded-lg px-2 py-1.5 text-right text-emerald-800 dark:text-emerald-300 font-bold tabular-nums"
              />
            </div>
            <div>
              <label className="text-slate-700 dark:text-slate-300 font-semibold block mb-1">
                Costo Unit. (S/)
              </label>
              <input
                type="number"
                step="0.01"
                value={purUnitPrice}
                onChange={(e) => {
                  setPurUnitPrice(Number(e.target.value));
                  setHasEdits(true);
                }}
                className="w-full bg-slate-50 dark:bg-slate-900 border border-slate-300 dark:border-slate-700 rounded-lg px-2 py-1.5 text-right text-slate-900 dark:text-white font-bold tabular-nums"
              />
            </div>
          </div>

          <div className="p-2.5 rounded-lg bg-brand-50/80 dark:bg-slate-900 border border-brand-200 dark:border-slate-700 flex items-center justify-between text-xs">
            <span className="text-slate-700 dark:text-slate-300 font-medium">
              Ingreso físico al lote (Compra + Bonificación):
            </span>
            <span className="font-extrabold text-brand-700 dark:text-brand-300 tabular-nums">
              {purQty + purBonus} presentaciones ({purLotCode || 'Lote Auto SL-ddMMyy'} • Venc:{' '}
              {formatDatePE(purExpDate)})
            </span>
          </div>

          <button
            type="submit"
            className="w-full py-2.5 rounded-lg bg-brand-600 hover:bg-brand-700 text-white font-bold shadow-sm"
          >
            Registrar Compra, Ingresar (Cant + Boni) al Lote y Recalcular COSP
          </button>
        </form>

        <div className="lg:col-span-7 bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl p-4 shadow-sm">
          <h3 className="text-sm font-bold text-slate-900 dark:text-white mb-3">
            Historial de Facturas y Guías de Compra
          </h3>
          <table className="w-full text-left border-collapse">
            <thead>
              <tr className="border-b border-slate-200 dark:border-slate-700 text-slate-500 dark:text-slate-400">
                <th className="py-2 px-2">Documento</th>
                <th className="py-2 px-2">Proveedor</th>
                <th className="py-2 px-2">Fecha Emisión</th>
                <th className="py-2 px-2 text-right">Subtotal</th>
                <th className="py-2 px-2 text-right">IGV</th>
                <th className="py-2 px-2 text-right">Total</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-200 dark:divide-slate-700">
              {purList.map((p) => (
                <tr key={p.id}>
                  <td className="py-2 px-2 font-bold font-mono text-slate-900 dark:text-white">
                    {p.doc_type} {p.series}-{p.number}
                  </td>
                  <td className="py-2 px-2">{p.supplier_name}</td>
                  <td className="py-2 px-2 tabular-nums">{formatDatePE(p.issue_date)}</td>
                  <td className="py-2 px-2 text-right tabular-nums">{formatPEN(p.subtotal)}</td>
                  <td className="py-2 px-2 text-right tabular-nums">{formatPEN(p.igv_total)}</td>
                  <td className="py-2 px-2 text-right font-bold text-emerald-700 dark:text-emerald-400 tabular-nums">
                    {formatPEN(p.total)}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </div>
    </div>
  );
}
