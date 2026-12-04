import React, { useEffect, useState } from 'react';
import { Boxes, FileSpreadsheet, Package, ShieldCheck } from 'lucide-react';
import {
  formatDatePE,
  formatPEN,
  PsychotropicBadge,
  SemaphoreBadge,
  StockBadge,
} from '../../components/ui/DesignSystem';
import { useAppShared } from '../../core/context/AppSharedContext';
import { MdiModuleProps } from '../../core/mdi/types';
import { useMdiWindow } from '../../core/mdi/WindowManagerContext';
import { Product } from '../../types/pharmacy';

export default function ProductDetailModule({ windowId, params }: MdiModuleProps) {
  const { warehouseId, dataVersion, notify } = useAppShared();
  const { openModule, setDirty, setMeta } = useMdiWindow(windowId);

  const initialProduct: Product | undefined = params?.product;
  const [product, setProduct] = useState<Product | undefined>(initialProduct);
  const [lots, setLots] = useState<any[]>([]);
  const [shelfNote, setShelfNote] = useState<string>('');
  const [savedNote, setSavedNote] = useState<string>('');

  useEffect(() => {
    if (!initialProduct?.id) return;
    setMeta({ title: `Ficha: ${initialProduct.sku}`, subtitle: initialProduct.name });
    fetch(`/api/inventory/lots?warehouseId=${warehouseId}&productId=${initialProduct.id}`)
      .then((r) => (r.ok ? r.json() : []))
      .then(setLots)
      .catch(() => {});

    fetch(`/api/catalog/products?q=${encodeURIComponent(initialProduct.sku)}&warehouseId=${warehouseId}`)
      .then((r) => (r.ok ? r.json() : []))
      .then((list: Product[]) => {
        const refreshed = list.find((item) => item.id === initialProduct.id);
        if (refreshed) setProduct(refreshed);
      })
      .catch(() => {});
  }, [initialProduct, warehouseId, dataVersion, setMeta]);

  useEffect(() => {
    const isModified = shelfNote !== savedNote;
    setDirty(
      isModified,
      `La ficha de ${product?.name || 'producto'} tiene una nota de verificación sin guardar.`,
    );
  }, [shelfNote, savedNote, product?.name, setDirty]);

  if (!product) {
    return (
      <div className="p-6 text-xs text-slate-500">
        No se recibió información del producto para esta ficha.
      </div>
    );
  }

  return (
    <div className="h-full overflow-y-auto p-4 space-y-4 text-xs">
      <div className="bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl p-4 shadow-sm flex flex-wrap items-start justify-between gap-4">
        <div className="space-y-1">
          <div className="flex flex-wrap items-center gap-2">
            <span className="px-2 py-0.5 rounded bg-slate-100 dark:bg-slate-700 font-mono font-bold text-slate-700 dark:text-slate-200">
              {product.sku}
            </span>
            <h2 className="text-base font-extrabold text-slate-900 dark:text-white flex items-center gap-2">
              <Package className="w-4 h-4 text-brand-600" />
              {product.name}
            </h2>
            {product.isPsychotropic && <PsychotropicBadge />}
          </div>
          <p className="text-brand-700 dark:text-brand-300 font-semibold">
            Principio Activo (DCI): {product.activeIngredientsSummary || 'No especificado'} • Acción:{' '}
            {product.therapeuticActionName || '—'}
          </p>
          <p className="text-slate-500 dark:text-slate-400">
            Laboratorio: <b>{product.laboratoryName}</b> • Anaquel: <b>{product.shelfLocation || '—'}</b>{' '}
            • Reg. Sanitario: <b>{product.sanitaryRegistration || '—'}</b>
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          <StockBadge
            stockBase={product.stockBase}
            minStock={product.minStock}
            unitCode={product.baseUnitCode}
          />
          <button
            type="button"
            onClick={() =>
              openModule('reports', {
                forceNew: true,
                title: `Kardex: ${product.sku}`,
                params: { initialMode: 'KARDEX_LOTS', productId: product.id },
                openInSplit: 'right',
              })
            }
            className="px-3 py-1.5 rounded-lg bg-brand-600 hover:bg-brand-700 text-white font-bold inline-flex items-center gap-1.5"
          >
            <FileSpreadsheet className="w-3.5 h-3.5" />
            Ver Kardex en Panel Derecho
          </button>
          <button
            type="button"
            onClick={() =>
              openModule('inventory', {
                forceNew: true,
                title: `Ajuste: ${product.sku}`,
                params: { productId: product.id },
              })
            }
            className="px-3 py-1.5 rounded-lg bg-slate-100 hover:bg-slate-200 dark:bg-slate-700 text-slate-800 dark:text-slate-100 font-bold border border-slate-300 dark:border-slate-600 inline-flex items-center gap-1.5"
          >
            <Boxes className="w-3.5 h-3.5" />
            Ajustar Stock
          </button>
        </div>
      </div>

      <div className="grid grid-cols-1 lg:grid-cols-12 gap-4">
        <div className="lg:col-span-5 bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl p-4 shadow-sm space-y-3">
          <h3 className="text-sm font-bold text-slate-900 dark:text-white border-b border-slate-200 dark:border-slate-700 pb-2">
            Presentaciones Comerciales y COSP
          </h3>
          <div className="flex items-center justify-between p-2.5 rounded-lg bg-slate-50 dark:bg-slate-900 border border-slate-200 dark:border-slate-700">
            <span className="text-slate-600 dark:text-slate-300 font-semibold">
              Costo Promedio Ponderado (COSP / {product.baseUnitCode}):
            </span>
            <span className="font-mono font-extrabold text-sm tabular-nums text-slate-900 dark:text-white">
              S/ {Number(product.avgCost).toFixed(4)}
            </span>
          </div>

          <table className="w-full text-left border-collapse">
            <thead>
              <tr className="border-b border-slate-200 dark:border-slate-700 text-slate-500">
                <th className="py-1.5 px-2">Presentación</th>
                <th className="py-1.5 px-2 text-right">Factor Base</th>
                <th className="py-1.5 px-2">Código Barras</th>
                <th className="py-1.5 px-2 text-right">PVP (Inc. IGV)</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-200 dark:divide-slate-700">
              {product.presentations.map((pr) => (
                <tr key={pr.id}>
                  <td className="py-1.5 px-2 font-bold">
                    {pr.unitName} ({pr.unitCode})
                  </td>
                  <td className="py-1.5 px-2 text-right tabular-nums">×{pr.factorBase}</td>
                  <td className="py-1.5 px-2 font-mono">{pr.barcode || '—'}</td>
                  <td className="py-1.5 px-2 text-right font-extrabold text-emerald-700 dark:text-emerald-400 tabular-nums">
                    {formatPEN(pr.priceInclIgv)}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>

          <form
            onSubmit={(e) => {
              e.preventDefault();
              setSavedNote(shelfNote);
              notify('ok', `Nota de verificación guardada en sesión para ${product.sku}.`);
            }}
            className="pt-2 border-t border-slate-200 dark:border-slate-700 space-y-2"
          >
            <label className="font-bold text-slate-700 dark:text-slate-300 flex items-center gap-1.5">
              <ShieldCheck className="w-3.5 h-3.5 text-brand-600" />
              Nota de Verificación Q.F. / Anaquel (Estado en Memoria)
            </label>
            <textarea
              rows={2}
              value={shelfNote}
              onChange={(e) => setShelfNote(e.target.value)}
              placeholder="Ej. Verificado lote físico en vitrina A-01..."
              className="w-full bg-slate-50 dark:bg-slate-900 border border-slate-300 dark:border-slate-700 rounded-lg px-2.5 py-1.5 text-slate-900 dark:text-white"
            />
            <button
              type="submit"
              className="px-3 py-1.5 rounded-lg bg-brand-600 hover:bg-brand-700 text-white font-bold"
            >
              Guardar Nota de Verificación
            </button>
          </form>
        </div>

        <div className="lg:col-span-7 bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl p-4 shadow-sm">
          <h3 className="text-sm font-bold text-slate-900 dark:text-white mb-3">
            Lotes en Almacén Activo (Orden FEFO)
          </h3>
          <table className="w-full text-left border-collapse">
            <thead>
              <tr className="border-b border-slate-200 dark:border-slate-700 text-slate-500">
                <th className="py-2 px-2">Lote</th>
                <th className="py-2 px-2">Vencimiento</th>
                <th className="py-2 px-2">Semáforo</th>
                <th className="py-2 px-2 text-right">Stock Inicial</th>
                <th className="py-2 px-2 text-right">Stock Actual</th>
                <th className="py-2 px-2">Estado</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-200 dark:divide-slate-700">
              {lots.map((l) => (
                <tr key={l.lot_id}>
                  <td className="py-2 px-2 font-mono font-bold text-slate-900 dark:text-white">
                    {l.lot_code}
                  </td>
                  <td className="py-2 px-2 tabular-nums">{formatDatePE(l.expiration_date)}</td>
                  <td className="py-2 px-2">
                    <SemaphoreBadge
                      semaphore={
                        l.days_to_expire < 0
                          ? 'VENCIDO'
                          : l.days_to_expire <= 30
                            ? 'ROJO_30'
                            : l.days_to_expire <= 90
                              ? 'AMARILLO_90'
                              : 'VERDE'
                      }
                      days={l.days_to_expire}
                    />
                  </td>
                  <td className="py-2 px-2 text-right tabular-nums">{l.stock_initial}</td>
                  <td className="py-2 px-2 text-right font-bold text-emerald-700 dark:text-emerald-400 tabular-nums">
                    {l.stock_base}
                  </td>
                  <td className="py-2 px-2">{l.status}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </div>
    </div>
  );
}
