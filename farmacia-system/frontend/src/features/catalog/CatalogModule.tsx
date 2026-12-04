import React, { useCallback, useEffect, useState } from 'react';
import { ExternalLink, Search } from 'lucide-react';
import { formatPEN, PsychotropicBadge, StockBadge } from '../../components/ui/DesignSystem';
import { useAppShared } from '../../core/context/AppSharedContext';
import { MdiModuleProps } from '../../core/mdi/types';
import { useMdiWindow } from '../../core/mdi/WindowManagerContext';
import { Product } from '../../types/pharmacy';

export default function CatalogModule({ windowId }: MdiModuleProps) {
  const { warehouseId, dataVersion } = useAppShared();
  const { openModule, setMeta } = useMdiWindow(windowId);

  const [filterText, setFilterText] = useState<string>('');
  const [products, setProducts] = useState<Product[]>([]);

  const loadProducts = useCallback(async () => {
    try {
      const res = await fetch(
        `/api/catalog/products?q=${encodeURIComponent(filterText)}&warehouseId=${warehouseId}`,
      );
      if (res.ok) setProducts(await res.json());
    } catch {
      // ignore
    }
  }, [filterText, warehouseId]);

  useEffect(() => {
    loadProducts();
  }, [loadProducts, dataVersion]);

  useEffect(() => {
    setMeta({ subtitle: `${products.length} medicamentos` });
  }, [products.length, setMeta]);

  const handleOpenProductRecord = (p: Product, inSplit?: 'right') => {
    openModule('product-detail', {
      recordKey: `prod-${p.id}`,
      title: `Ficha: ${p.sku}`,
      subtitle: p.name,
      params: { product: p },
      openInSplit: inSplit,
    });
  };

  return (
    <div className="h-full overflow-y-auto p-3">
      <div className="bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl p-4 text-xs shadow-sm space-y-3">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div>
            <h2 className="text-sm font-bold text-slate-900 dark:text-white">
              Maestro de Productos (Normalizado 3FN: Presentaciones Múltiples, DCI y COSP)
            </h2>
            <p className="text-[11px] text-slate-500 dark:text-slate-400">
              Abra múltiples fichas de productos en pestañas independientes o en pantalla dividida para comparar.
            </p>
          </div>
          <div className="relative w-72">
            <Search className="w-3.5 h-3.5 text-slate-400 absolute left-2.5 top-1/2 -translate-y-1/2" />
            <input
              type="text"
              value={filterText}
              onChange={(e) => setFilterText(e.target.value)}
              placeholder="Filtrar catálogo por nombre, SKU, DCI..."
              className="w-full bg-slate-50 dark:bg-slate-900 border border-slate-300 dark:border-slate-700 rounded-lg pl-8 pr-3 py-1.5 text-xs text-slate-900 dark:text-white"
            />
          </div>
        </div>

        <table className="w-full text-left border-collapse">
          <thead>
            <tr className="border-b border-slate-200 dark:border-slate-700 text-slate-500 dark:text-slate-400">
              <th className="py-2 px-2">SKU</th>
              <th className="py-2 px-2">Descripción Comercial</th>
              <th className="py-2 px-2">Principios Activos (DCI)</th>
              <th className="py-2 px-2">Laboratorio</th>
              <th className="py-2 px-2 text-right">COSP Unit.</th>
              <th className="py-2 px-2 text-right">Stock Base</th>
              <th className="py-2 px-2">Presentaciones</th>
              <th className="py-2 px-2 text-right">Ficha</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-200 dark:divide-slate-700">
            {products.map((p) => (
              <tr key={p.id} className="hover:bg-slate-50 dark:hover:bg-slate-700/40">
                <td className="py-2 px-2 font-mono text-slate-600 dark:text-slate-300">{p.sku}</td>
                <td className="py-2 px-2 font-bold text-slate-900 dark:text-white">
                  <div className="flex flex-wrap items-center gap-1.5">
                    <span>{p.name}</span>
                    {p.isPsychotropic && <PsychotropicBadge />}
                  </div>
                </td>
                <td className="py-2 px-2 text-brand-700 dark:text-brand-300 font-semibold">
                  {p.activeIngredientsSummary}
                </td>
                <td className="py-2 px-2">{p.laboratoryName}</td>
                <td className="py-2 px-2 text-right font-mono tabular-nums">
                  S/ {Number(p.avgCost).toFixed(4)}
                </td>
                <td className="py-2 px-2 text-right">
                  <StockBadge stockBase={p.stockBase} minStock={p.minStock} unitCode={p.baseUnitCode} />
                </td>
                <td className="py-2 px-2">
                  <div className="flex flex-wrap gap-1">
                    {p.presentations.map((pr) => (
                      <span
                        key={pr.id}
                        className="px-2 py-0.5 bg-slate-100 dark:bg-slate-700 border border-slate-200 dark:border-slate-600 rounded text-slate-800 dark:text-slate-200 tabular-nums"
                      >
                        {pr.unitCode} ×{pr.factorBase}: <b>{formatPEN(pr.priceInclIgv)}</b>
                      </span>
                    ))}
                  </div>
                </td>
                <td className="py-2 px-2 text-right">
                  <div className="inline-flex items-center gap-1">
                    <button
                      type="button"
                      onClick={() => handleOpenProductRecord(p)}
                      className="px-2 py-1 rounded bg-brand-50 hover:bg-brand-600 hover:text-white dark:bg-slate-700 text-brand-700 dark:text-brand-200 border border-brand-200 dark:border-slate-600 font-bold inline-flex items-center gap-1 transition-colors"
                    >
                      <ExternalLink className="w-3 h-3" />
                      Abrir Ficha
                    </button>
                  </div>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </div>
  );
}
