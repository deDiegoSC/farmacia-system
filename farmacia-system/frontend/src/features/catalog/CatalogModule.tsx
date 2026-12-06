import React, { useCallback, useEffect, useState } from 'react';
import { Database, ExternalLink, Package, Plus, Search } from 'lucide-react';
import { formatPEN, Modal, PsychotropicBadge, StockBadge } from '../../components/ui/DesignSystem';
import { useAppShared } from '../../core/context/AppSharedContext';
import { MdiModuleProps } from '../../core/mdi/types';
import { useMdiWindow } from '../../core/mdi/WindowManagerContext';
import { parseJsonSafe } from '../../core/utils/uuid';
import { Product } from '../../types/pharmacy';
import PharmaMastersPanel from './PharmaMastersPanel';

type CatalogTab = 'PRODUCTS' | 'MASTERS';

export default function CatalogModule({ windowId, params }: MdiModuleProps) {
  const { warehouseId, dataVersion, masters, hasPermission, broadcastDataChange, notify } = useAppShared();
  const { openModule, setMeta } = useMdiWindow(windowId);
  const canWriteCatalog = hasPermission('CATALOG_WRITE');
  const [activeTab, setActiveTab] = useState<CatalogTab>(() =>
    params?.initialTab === 'MASTERS' ? 'MASTERS' : 'PRODUCTS',
  );

  useEffect(() => {
    if (params?.initialTab === 'MASTERS' || params?.initialTab === 'PRODUCTS') {
      setActiveTab(params.initialTab);
    }
  }, [params?.initialTab, params?._navTs]);
  const [showNewModal, setShowNewModal] = useState(false);
  const [creatingProduct, setCreatingProduct] = useState(false);
  const [newProd, setNewProd] = useState({
    sku: '',
    name: '',
    laboratoryId: 0,
    therapeuticActionId: 0,
    pharmaceuticalFormId: 0,
    baseUnitId: 0,
    allowFraction: true,
    taxTypeCode: 'GRAVADO',
    maxDiscountPct: '5',
    incentivePerPack: '0',
    minStock: '10',
    shelfLocation: '',
    sanitaryRegistration: '',
    digemidCode: '',
    isPsychotropic: false,
    requiresPrescription: false,
    defaultPriceInclIgv: '10.00',
    defaultBarcode: '',
    activeIngredientId: 0,
    concentration: '',
  });

  const openCreateModal = () => {
    setNewProd({
      sku: '',
      name: '',
      laboratoryId: masters.laboratories[0]?.id || 0,
      therapeuticActionId: masters.therapeuticActions[0]?.id || 0,
      pharmaceuticalFormId: masters.pharmaceuticalForms[0]?.id || 0,
      baseUnitId: masters.units[0]?.id || 1,
      allowFraction: true,
      taxTypeCode: masters.taxTypes?.[0]?.code || 'GRAVADO',
      maxDiscountPct: '5',
      incentivePerPack: '0',
      minStock: '10',
      shelfLocation: '',
      sanitaryRegistration: '',
      digemidCode: '',
      isPsychotropic: false,
      requiresPrescription: false,
      defaultPriceInclIgv: '10.00',
      defaultBarcode: '',
      activeIngredientId: 0,
      concentration: '',
    });
    setShowNewModal(true);
  };

  const handleCreateProduct = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!newProd.sku.trim() || !newProd.name.trim()) {
      notify('err', 'Ingrese SKU y nombre del producto');
      return;
    }
    setCreatingProduct(true);
    try {
      const res = await fetch('/api/catalog/products', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          sku: newProd.sku.trim(),
          name: newProd.name.trim(),
          laboratoryId: Number(newProd.laboratoryId) > 0 ? Number(newProd.laboratoryId) : null,
          therapeuticActionId: Number(newProd.therapeuticActionId) > 0 ? Number(newProd.therapeuticActionId) : null,
          pharmaceuticalFormId: Number(newProd.pharmaceuticalFormId) > 0 ? Number(newProd.pharmaceuticalFormId) : null,
          baseUnitId: Number(newProd.baseUnitId),
          allowFraction: newProd.allowFraction,
          taxTypeCode: newProd.taxTypeCode,
          maxDiscountPct: Number(newProd.maxDiscountPct || 0),
          incentivePerPack: Number(newProd.incentivePerPack || 0),
          minStock: Number(newProd.minStock || 0),
          shelfLocation: newProd.shelfLocation.trim(),
          sanitaryRegistration: newProd.sanitaryRegistration.trim(),
          digemidCode: newProd.digemidCode.trim() || null,
          isPsychotropic: newProd.isPsychotropic,
          requiresPrescription: newProd.requiresPrescription,
          presentations: [
            {
              unitId: Number(newProd.baseUnitId),
              factorBase: 1,
              priceInclIgv: Number(newProd.defaultPriceInclIgv || 0),
              isDefaultSale: true,
              barcode: newProd.defaultBarcode.trim() || null,
            },
          ],
          ingredients:
            Number(newProd.activeIngredientId) > 0
              ? [
                  {
                    activeIngredientId: Number(newProd.activeIngredientId),
                    concentration: newProd.concentration.trim() || 'Estándar',
                  },
                ]
              : [],
        }),
      });
      const data = await parseJsonSafe(res);
      if (!res.ok) {
        notify('err', data.message || 'No se pudo registrar el producto');
        return;
      }
      notify('ok', `Producto ${newProd.sku.trim()} registrado correctamente`);
      setShowNewModal(false);
      broadcastDataChange();
    } catch {
      notify('err', 'Error de conexión al crear producto');
    } finally {
      setCreatingProduct(false);
    }
  };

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

  const mastersCount =
    (masters.laboratories?.length || 0) +
    (masters.therapeuticActions?.length || 0) +
    (masters.activeIngredients?.length || 0);
  const missingBasicMasters =
    masters.laboratories.length === 0 ||
    masters.therapeuticActions.length === 0 ||
    masters.activeIngredients.length === 0;

  return (
    <div className="h-full overflow-y-auto p-3 space-y-3">
      <div className="flex flex-wrap items-center gap-2">
        <button
          type="button"
          onClick={() => setActiveTab('PRODUCTS')}
          className={`inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg border text-xs font-bold transition-colors ${
            activeTab === 'PRODUCTS'
              ? 'bg-brand-600 text-white border-brand-600 shadow-sm'
              : 'bg-white dark:bg-slate-900 border-[var(--surface-border)] text-slate-700 dark:text-slate-200 hover:bg-[var(--surface-tint)]'
          }`}
        >
          <Package className="w-3.5 h-3.5" aria-hidden="true" />
          Productos ({products.length})
        </button>
        <button
          type="button"
          onClick={() => setActiveTab('MASTERS')}
          className={`inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg border text-xs font-bold transition-colors ${
            activeTab === 'MASTERS'
              ? 'bg-brand-600 text-white border-brand-600 shadow-sm'
              : 'bg-white dark:bg-slate-900 border-[var(--surface-border)] text-slate-700 dark:text-slate-200 hover:bg-[var(--surface-tint)]'
          }`}
        >
          <Database className="w-3.5 h-3.5" aria-hidden="true" />
          Maestros Farmacéuticos ({mastersCount})
        </button>
      </div>

      {activeTab === 'MASTERS' ? (
        <PharmaMastersPanel />
      ) : (
      <div className="bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl p-4 text-xs shadow-sm space-y-3">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div>
            <h2 className="text-sm font-bold text-slate-900 dark:text-white">
              Catálogo de Productos
            </h2>
            <p className="text-[11px] text-slate-500 dark:text-slate-400">
              Abra múltiples fichas de productos en pestañas independientes o en pantalla dividida para comparar.
            </p>
            {canWriteCatalog && (
              <button
                type="button"
                onClick={openCreateModal}
                className="mt-2 inline-flex items-center gap-1.5 rounded-lg bg-brand-600 px-3 py-1.5 text-xs font-bold text-white hover:bg-brand-700"
              >
                <Plus className="h-3.5 w-3.5" aria-hidden="true" /> Nuevo Producto
              </button>
            )}
            <Modal
              open={showNewModal}
              onClose={() => setShowNewModal(false)}
              title="Registrar Nuevo Producto Farmacéutico"
              maxWidth="max-w-3xl"
            >
              <form onSubmit={handleCreateProduct} className="space-y-3 text-xs">
                <div className="grid grid-cols-3 gap-2">
                  <div>
                    <label className="block font-semibold mb-1">SKU *</label>
                    <input
                      value={newProd.sku}
                      onChange={(e) => setNewProd((p) => ({ ...p, sku: e.target.value }))}
                      placeholder="PROD-0099"
                      required
                      className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2.5 py-1.5"
                    />
                  </div>
                  <div className="col-span-2">
                    <label className="block font-semibold mb-1">Nombre Comercial *</label>
                    <input
                      value={newProd.name}
                      onChange={(e) => setNewProd((p) => ({ ...p, name: e.target.value }))}
                      placeholder="Paracetamol 500mg Tab x 100"
                      required
                      className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2.5 py-1.5"
                    />
                  </div>
                </div>
                <div className="grid grid-cols-3 gap-2">
                  <div>
                    <label className="block font-semibold mb-1">Laboratorio</label>
                    <select
                      value={newProd.laboratoryId}
                      onChange={(e) => setNewProd((p) => ({ ...p, laboratoryId: Number(e.target.value) }))}
                      className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2 py-1.5"
                    >
                      <option value={0}>-- Sin asignar --</option>
                      {masters.laboratories.map((l: any) => (
                        <option key={l.id} value={l.id}>
                          {l.name}
                        </option>
                      ))}
                    </select>
                  </div>
                  <div>
                    <label className="block font-semibold mb-1">Acción Terapéutica</label>
                    <select
                      value={newProd.therapeuticActionId}
                      onChange={(e) => setNewProd((p) => ({ ...p, therapeuticActionId: Number(e.target.value) }))}
                      className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2 py-1.5"
                    >
                      <option value={0}>-- Sin asignar --</option>
                      {masters.therapeuticActions.map((t: any) => (
                        <option key={t.id} value={t.id}>
                          {t.name}
                        </option>
                      ))}
                    </select>
                  </div>
                  <div>
                    <label className="block font-semibold mb-1">Forma Farmacéutica</label>
                    <select
                      value={newProd.pharmaceuticalFormId}
                      onChange={(e) => setNewProd((p) => ({ ...p, pharmaceuticalFormId: Number(e.target.value) }))}
                      className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2 py-1.5"
                    >
                      <option value={0}>-- Sin asignar --</option>
                      {masters.pharmaceuticalForms.map((f: any) => (
                        <option key={f.id} value={f.id}>
                          {f.name}
                        </option>
                      ))}
                    </select>
                  </div>
                </div>
                {missingBasicMasters && (
                  <div className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-amber-200 dark:border-amber-800 bg-amber-50 dark:bg-amber-950/40 px-2.5 py-2 text-[11px] text-amber-900 dark:text-amber-200">
                    <span>
                      Faltan maestros farmacéuticos por registrar (Laboratorios, Acciones Terapéuticas o DCI).
                    </span>
                    <button
                      type="button"
                      onClick={() => {
                        setShowNewModal(false);
                        setActiveTab('MASTERS');
                      }}
                      className="rounded-md bg-amber-600 hover:bg-amber-700 text-white font-bold px-2.5 py-1"
                    >
                      Gestionar Maestros
                    </button>
                  </div>
                )}
                <div className="grid grid-cols-4 gap-2">
                  <div>
                    <label className="block font-semibold mb-1">Unidad Base</label>
                    <select
                      value={newProd.baseUnitId}
                      onChange={(e) => setNewProd((p) => ({ ...p, baseUnitId: Number(e.target.value) }))}
                      className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2 py-1.5"
                    >
                      {masters.units.map((u: any) => (
                        <option key={u.id} value={u.id}>
                          {u.name} ({u.code})
                        </option>
                      ))}
                    </select>
                  </div>
                  <div>
                    <label className="block font-semibold mb-1">Tributación</label>
                    <select
                      value={newProd.taxTypeCode}
                      onChange={(e) => setNewProd((p) => ({ ...p, taxTypeCode: e.target.value }))}
                      className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2 py-1.5"
                    >
                      {(masters.taxTypes || [{ code: 'GRAVADO' }, { code: 'EXONERADO' }, { code: 'INAFECTO' }]).map((tx: any) => (
                        <option key={tx.code} value={tx.code}>
                          {tx.code}
                        </option>
                      ))}
                    </select>
                  </div>
                  <div>
                    <label className="block font-semibold mb-1">PVP Base (S/) *</label>
                    <input
                      type="number"
                      step="0.01"
                      min="0"
                      value={newProd.defaultPriceInclIgv}
                      onChange={(e) => setNewProd((p) => ({ ...p, defaultPriceInclIgv: e.target.value }))}
                      required
                      className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2 py-1.5"
                    />
                  </div>
                  <div>
                    <label className="block font-semibold mb-1">Código Barras</label>
                    <input
                      value={newProd.defaultBarcode}
                      onChange={(e) => setNewProd((p) => ({ ...p, defaultBarcode: e.target.value }))}
                      placeholder="775..."
                      className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2 py-1.5"
                    />
                  </div>
                </div>
                <div className="grid grid-cols-4 gap-2">
                  <div>
                    <label className="block font-semibold mb-1">DCI / Principio Activo</label>
                    <select
                      value={newProd.activeIngredientId}
                      onChange={(e) => setNewProd((p) => ({ ...p, activeIngredientId: Number(e.target.value) }))}
                      className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2 py-1.5"
                    >
                      <option value={0}>-- Opcional --</option>
                      {masters.activeIngredients.map((ai: any) => (
                        <option key={ai.id} value={ai.id}>
                          {ai.name}
                        </option>
                      ))}
                    </select>
                  </div>
                  <div>
                    <label className="block font-semibold mb-1">Concentración</label>
                    <input
                      value={newProd.concentration}
                      onChange={(e) => setNewProd((p) => ({ ...p, concentration: e.target.value }))}
                      placeholder="500 mg"
                      className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2 py-1.5"
                    />
                  </div>
                  <div>
                    <label className="block font-semibold mb-1">Desc. Máx (%)</label>
                    <input
                      type="number"
                      step="0.5"
                      min="0"
                      max="100"
                      value={newProd.maxDiscountPct}
                      onChange={(e) => setNewProd((p) => ({ ...p, maxDiscountPct: e.target.value }))}
                      className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2 py-1.5"
                    />
                  </div>
                  <div>
                    <label className="block font-semibold mb-1">Stock Mínimo</label>
                    <input
                      type="number"
                      min="0"
                      value={newProd.minStock}
                      onChange={(e) => setNewProd((p) => ({ ...p, minStock: e.target.value }))}
                      className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2 py-1.5"
                    />
                  </div>
                </div>
                <div className="grid grid-cols-3 gap-2">
                  <input
                    value={newProd.shelfLocation}
                    onChange={(e) => setNewProd((p) => ({ ...p, shelfLocation: e.target.value }))}
                    placeholder="Ubicación Anaquel (ej. A-03)"
                    className="rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2 py-1.5"
                  />
                  <input
                    value={newProd.sanitaryRegistration}
                    onChange={(e) => setNewProd((p) => ({ ...p, sanitaryRegistration: e.target.value }))}
                    placeholder="Reg. Sanitario DIGEMID"
                    className="rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2 py-1.5"
                  />
                  <input
                    value={newProd.digemidCode}
                    onChange={(e) => setNewProd((p) => ({ ...p, digemidCode: e.target.value }))}
                    placeholder="Cód. Catálogo OPPF (DIGEMID)"
                    maxLength={20}
                    className="rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2 py-1.5 font-mono"
                  />
                </div>
                <div className="flex flex-wrap items-center gap-5 pt-1">
                  <label className="inline-flex items-center gap-1.5 cursor-pointer">
                    <input
                      type="checkbox"
                      checked={newProd.allowFraction}
                      onChange={(e) => setNewProd((p) => ({ ...p, allowFraction: e.target.checked }))}
                    />
                    Fraccionable
                  </label>
                  <label className="inline-flex items-center gap-1.5 cursor-pointer">
                    <input
                      type="checkbox"
                      checked={newProd.isPsychotropic}
                      onChange={(e) => setNewProd((p) => ({ ...p, isPsychotropic: e.target.checked }))}
                    />
                    Psicotrópico
                  </label>
                  <label className="inline-flex items-center gap-1.5 cursor-pointer">
                    <input
                      type="checkbox"
                      checked={newProd.requiresPrescription}
                      onChange={(e) => setNewProd((p) => ({ ...p, requiresPrescription: e.target.checked }))}
                    />
                    Receta
                  </label>
                </div>
                <div className="flex justify-end gap-2 pt-2">
                  <button
                    type="button"
                    onClick={() => setShowNewModal(false)}
                    className="rounded-lg border border-slate-300 px-3 py-1.5 font-semibold"
                  >
                    Cancelar
                  </button>
                  <button
                    type="submit"
                    disabled={creatingProduct}
                    className="rounded-lg bg-brand-600 px-4 py-1.5 font-bold text-white hover:bg-brand-700 disabled:opacity-50"
                  >
                    {creatingProduct ? 'Guardando...' : 'Guardar Producto'}
                  </button>
                </div>
              </form>
            </Modal>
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
      )}
    </div>
  );
}
