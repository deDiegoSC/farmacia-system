import React, { useEffect, useState } from 'react';
import { Boxes, Edit3, FileSpreadsheet, History, Package, Plus, ShieldCheck } from 'lucide-react';
import {
  formatDatePE,
  formatPEN,
  Modal,
  PsychotropicBadge,
  SemaphoreBadge,
  StockBadge,
} from '../../components/ui/DesignSystem';
import { useAppShared } from '../../core/context/AppSharedContext';
import { MdiModuleProps } from '../../core/mdi/types';
import { useMdiWindow } from '../../core/mdi/WindowManagerContext';
import { parseJsonSafe } from '../../core/utils/uuid';
import { Product } from '../../types/pharmacy';

export default function ProductDetailModule({ windowId, params }: MdiModuleProps) {
  const { warehouseId, dataVersion, masters, notify, hasPermission, broadcastDataChange } = useAppShared();
  const { openModule, setDirty, setMeta } = useMdiWindow(windowId);
  const canWriteCatalog = hasPermission('CATALOG_WRITE');

  const initialProduct: Product | undefined = params?.product;
  const [product, setProduct] = useState<Product | undefined>(initialProduct);
  const [lots, setLots] = useState<any[]>([]);
  const [shelfNote, setShelfNote] = useState<string>('');
  const [savedNote, setSavedNote] = useState<string>('');
  const [priceHistory, setPriceHistory] = useState<any[]>([]);
  const [editingPres, setEditingPres] = useState<any | null>(null);
  const [newPriceInput, setNewPriceInput] = useState<string>('');
  const [savingPrice, setSavingPrice] = useState<boolean>(false);

  const [editProdModalOpen, setEditProdModalOpen] = useState<boolean>(false);
  const [savingProduct, setSavingProduct] = useState<boolean>(false);
  const [editProdForm, setEditProdForm] = useState({
    name: '',
    laboratoryId: 0,
    therapeuticActionId: 0,
    allowFraction: true,
    maxDiscountPct: '0',
    incentivePerPack: '0',
    minStock: '0',
    shelfLocation: '',
    sanitaryRegistration: '',
    digemidCode: '',
    isPsychotropic: false,
    requiresPrescription: false,
  });

  const [addPresModalOpen, setAddPresModalOpen] = useState<boolean>(false);
  const [savingNewPres, setSavingNewPres] = useState<boolean>(false);
  const [newPresForm, setNewPresForm] = useState({
    unitId: 0,
    factorBase: '10',
    priceInclIgv: '10.00',
    barcode: '',
    isDefaultSale: false,
  });

  const openEditProductModal = () => {
    if (!product) return;
    setEditProdForm({
      name: product.name || '',
      laboratoryId: product.laboratoryId || masters.laboratories[0]?.id || 0,
      therapeuticActionId: product.therapeuticActionId || masters.therapeuticActions[0]?.id || 0,
      allowFraction: Boolean(product.allowFraction),
      maxDiscountPct: String(product.maxDiscountPct ?? 0),
      incentivePerPack: String(product.incentivePerPack ?? 0),
      minStock: String(product.minStock ?? 0),
      shelfLocation: product.shelfLocation || '',
      sanitaryRegistration: product.sanitaryRegistration || '',
      digemidCode: product.digemidCode || '',
      isPsychotropic: Boolean(product.isPsychotropic),
      requiresPrescription: Boolean(product.requiresPrescription),
    });
    setEditProdModalOpen(true);
  };

  const handleSaveProduct = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!product || !editProdForm.name.trim()) {
      notify('err', 'El nombre del producto es obligatorio.');
      return;
    }
    setSavingProduct(true);
    try {
      const res = await fetch(`/api/catalog/products/${product.id}`, {
        method: 'PUT',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          name: editProdForm.name.trim(),
          laboratoryId: Number(editProdForm.laboratoryId) || null,
          therapeuticActionId: Number(editProdForm.therapeuticActionId) || null,
          allowFraction: editProdForm.allowFraction,
          maxDiscountPct: Number(editProdForm.maxDiscountPct || 0),
          incentivePerPack: Number(editProdForm.incentivePerPack || 0),
          minStock: Number(editProdForm.minStock || 0),
          shelfLocation: editProdForm.shelfLocation.trim(),
          sanitaryRegistration: editProdForm.sanitaryRegistration.trim(),
          digemidCode: editProdForm.digemidCode.trim(),
          isPsychotropic: editProdForm.isPsychotropic,
          requiresPrescription: editProdForm.requiresPrescription,
        }),
      });
      const data = await parseJsonSafe(res);
      if (!res.ok) {
        notify('err', data?.message || 'No se pudo actualizar el producto.');
        return;
      }
      notify('ok', `Producto ${product.sku} actualizado correctamente.`);
      setEditProdModalOpen(false);
      broadcastDataChange();
    } catch {
      notify('err', 'Error de conexión al actualizar producto.');
    } finally {
      setSavingProduct(false);
    }
  };

  const openAddPresModal = () => {
    if (!product) return;
    const usedUnitIds = new Set(product.presentations.map((pr) => pr.unitId));
    const availableUnits = masters.units.filter((u: any) => !usedUnitIds.has(u.id));
    setNewPresForm({
      unitId: availableUnits[0]?.id || masters.units[0]?.id || 1,
      factorBase: '10',
      priceInclIgv: '10.00',
      barcode: '',
      isDefaultSale: false,
    });
    setAddPresModalOpen(true);
  };

  const handleAddPresentation = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!product) return;
    const factor = Number(newPresForm.factorBase);
    const price = Number(newPresForm.priceInclIgv);
    if (!Number.isInteger(factor) || factor < 1) {
      notify('err', 'El factor base debe ser un número entero mayor o igual a 1.');
      return;
    }
    if (!Number.isFinite(price) || price < 0) {
      notify('err', 'Ingrese un PVP válido mayor o igual a 0.');
      return;
    }
    setSavingNewPres(true);
    try {
      const res = await fetch(`/api/catalog/products/${product.id}/presentations`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          unitId: Number(newPresForm.unitId),
          factorBase: factor,
          priceInclIgv: price,
          isDefaultSale: newPresForm.isDefaultSale,
          barcode: newPresForm.barcode.trim() || null,
        }),
      });
      const data = await parseJsonSafe(res);
      if (!res.ok) {
        notify('err', data?.message || 'No se pudo agregar la presentación.');
        return;
      }
      notify('ok', 'Nueva presentación agregada al producto.');
      setAddPresModalOpen(false);
      broadcastDataChange();
      loadPriceHistory(product.id);
    } catch {
      notify('err', 'Error de conexión al agregar presentación.');
    } finally {
      setSavingNewPres(false);
    }
  };

  const loadPriceHistory = async (prodId: number) => {
    try {
      const res = await fetch(`/api/catalog/products/${prodId}/price-history`);
      if (res.ok) {
        const rows = await res.json();
        setPriceHistory(Array.isArray(rows) ? rows : []);
      }
    } catch {
      // ignore background fetch error
    }
  };

  useEffect(() => {
    if (product?.id) {
      loadPriceHistory(product.id);
    }
  }, [product?.id, dataVersion]);

  const handleSavePrice = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!editingPres || !product) return;
    const numeric = Number(newPriceInput);
    if (!Number.isFinite(numeric) || numeric < 0) {
      notify('err', 'Ingrese un precio válido mayor o igual a 0');
      return;
    }
    setSavingPrice(true);
    try {
      const res = await fetch(`/api/catalog/presentations/${editingPres.id}/price`, {
        method: 'PATCH',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ newPriceInclIgv: numeric }),
      });
      const data = await parseJsonSafe(res);
      if (!res.ok) {
        notify('err', data.message || 'No se pudo actualizar el PVP');
        return;
      }
      setProduct((prev) =>
        prev
          ? {
              ...prev,
              presentations: prev.presentations.map((pr) =>
                pr.id === editingPres.id ? { ...pr, priceInclIgv: Number(data.newPrice ?? numeric) } : pr
              ),
            }
          : prev
      );
      notify('ok', `PVP actualizado de ${formatPEN(data.oldPrice)} a ${formatPEN(data.newPrice)}`);
      setEditingPres(null);
      broadcastDataChange();
      loadPriceHistory(product.id);
    } catch {
      notify('err', 'Error de conexión al actualizar PVP');
    } finally {
      setSavingPrice(false);
    }
  };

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
        if (refreshed) {
          setProduct(refreshed);
          setMeta({ title: `Ficha: ${refreshed.sku}`, subtitle: refreshed.name });
        }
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
            • Reg. Sanitario: <b>{product.sanitaryRegistration || '—'}</b> • Cód. DIGEMID (OPPF):{' '}
            <b className="font-mono">{product.digemidCode || '—'}</b>
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          <StockBadge
            stockBase={product.stockBase}
            minStock={product.minStock}
            unitCode={product.baseUnitCode}
          />
          {canWriteCatalog && (
            <button
              type="button"
              onClick={openEditProductModal}
              className="px-3 py-1.5 rounded-lg bg-slate-100 hover:bg-slate-200 dark:bg-slate-700 text-slate-800 dark:text-slate-100 font-bold border border-slate-300 dark:border-slate-600 inline-flex items-center gap-1.5"
            >
              <Edit3 className="w-3.5 h-3.5" aria-hidden="true" />
              Editar Producto
            </button>
          )}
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
          <div className="flex flex-wrap items-center justify-between gap-2 border-b border-slate-200 dark:border-slate-700 pb-2">
            <h3 className="text-sm font-bold text-slate-900 dark:text-white">
              Presentaciones Comerciales y COSP
            </h3>
            {canWriteCatalog && (
              <button
                type="button"
                onClick={openAddPresModal}
                className="inline-flex items-center gap-1 rounded-lg bg-brand-600 hover:bg-brand-700 text-white px-2.5 py-1 text-[11px] font-bold"
              >
                <Plus className="w-3 h-3" aria-hidden="true" /> Agregar Presentación
              </button>
            )}
          </div>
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
                {canWriteCatalog && <th className="py-1.5 px-2 text-right">Acción</th>}
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-200 dark:divide-slate-700">
              {product.presentations.map((pr) => (
                <tr key={pr.id}>
                  <td className="py-1.5 px-2 font-bold">
                    <div>{pr.unitName} ({pr.unitCode})</div>
                    {pr.isDefaultSale && (
                      <span className="inline-block mt-0.5 px-1.5 py-0 rounded bg-brand-50 text-brand-700 dark:bg-brand-950/60 dark:text-brand-300 text-[10px] font-semibold">
                        Predeterminada POS
                      </span>
                    )}
                  </td>
                  <td className="py-1.5 px-2 text-right tabular-nums">×{pr.factorBase}</td>
                  <td className="py-1.5 px-2 font-mono">{pr.barcode || '—'}</td>
                  <td className="py-1.5 px-2 text-right font-extrabold text-emerald-700 dark:text-emerald-400 tabular-nums">
                    {formatPEN(pr.priceInclIgv)}
                  </td>
                  {canWriteCatalog && (
                    <td className="py-1.5 px-2 text-right">
                      <button
                        type="button"
                        onClick={() => {
                          setEditingPres(pr);
                          setNewPriceInput(String(pr.priceInclIgv ?? ''));
                        }}
                        className="inline-flex items-center gap-1 rounded border border-slate-300 dark:border-slate-600 px-2 py-0.5 text-[11px] font-semibold hover:bg-slate-100 dark:hover:bg-slate-800"
                      >
                        <Edit3 className="w-3 h-3" /> Editar PVP
                      </button>
                    </td>
                  )}
                </tr>
              ))}
            </tbody>
          </table>

          <div className="pt-2 border-t border-slate-200 dark:border-slate-700 space-y-1.5">
            <div className="flex items-center justify-between text-xs font-bold text-slate-700 dark:text-slate-300">
              <span className="flex items-center gap-1.5">
                <History className="w-3.5 h-3.5 text-brand-600" />
                Historial de Precios (Auditado)
              </span>
              <span className="text-[11px] font-normal text-slate-500">{priceHistory.length} cambio(s)</span>
            </div>
            {priceHistory.length === 0 ? (
              <p className="text-[11px] text-slate-500 italic">Sin cambios de precio registrados.</p>
            ) : (
              <div className="max-h-36 overflow-y-auto rounded border border-slate-200 dark:border-slate-700">
                <table className="w-full text-[11px]">
                  <thead className="bg-slate-50 dark:bg-slate-800/60 text-slate-500">
                    <tr>
                      <th className="py-1 px-2 text-left">Fecha</th>
                      <th className="py-1 px-2 text-left">Pres.</th>
                      <th className="py-1 px-2 text-right">Anterior</th>
                      <th className="py-1 px-2 text-right">Nuevo</th>
                      <th className="py-1 px-2 text-left">Usuario</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-slate-200 dark:divide-slate-700">
                    {priceHistory.map((h: any) => (
                      <tr key={h.id}>
                        <td className="py-1 px-2 whitespace-nowrap">{formatDatePE(h.changed_at)}</td>
                        <td className="py-1 px-2 font-semibold">{h.unit_code}</td>
                        <td className="py-1 px-2 text-right tabular-nums text-slate-500">
                          {h.old_price != null ? formatPEN(h.old_price) : '—'}
                        </td>
                        <td className="py-1 px-2 text-right tabular-nums font-bold text-emerald-700 dark:text-emerald-400">
                          {formatPEN(h.new_price)}
                        </td>
                        <td className="py-1 px-2">{h.changed_by_username || 'sistema'}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </div>

          <Modal
            open={!!editingPres}
            onClose={() => setEditingPres(null)}
            title={editingPres ? `Editar PVP — ${editingPres.unitName} (${editingPres.unitCode})` : 'Editar PVP'}
            maxWidth="max-w-sm"
          >
            <form onSubmit={handleSavePrice} className="space-y-3 text-xs">
              <div>
                <p className="text-slate-500 mb-1">
                  Precio actual: <strong className="text-slate-900 dark:text-white">{formatPEN(editingPres?.priceInclIgv || 0)}</strong>
                </p>
                <label className="block font-semibold mb-1">Nuevo PVP (Inc. IGV, S/)</label>
                <input
                  type="number"
                  step="0.01"
                  min="0"
                  required
                  autoFocus
                  value={newPriceInput}
                  onChange={(e) => setNewPriceInput(e.target.value)}
                  className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-3 py-2 font-bold text-sm"
                />
              </div>
              <div className="flex justify-end gap-2">
                <button
                  type="button"
                  onClick={() => setEditingPres(null)}
                  className="rounded-lg border border-slate-300 px-3 py-1.5 font-semibold"
                >
                  Cancelar
                </button>
                <button
                  type="submit"
                  disabled={savingPrice}
                  className="rounded-lg bg-emerald-600 px-4 py-1.5 font-bold text-white hover:bg-emerald-700 disabled:opacity-50"
                >
                  {savingPrice ? 'Guardando...' : 'Confirmar PVP'}
                </button>
              </div>
            </form>
          </Modal>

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

      <Modal
        open={editProdModalOpen}
        onClose={() => setEditProdModalOpen(false)}
        title={`Editar Producto — ${product.sku}`}
        maxWidth="max-w-xl"
      >
        <form onSubmit={handleSaveProduct} className="space-y-3 text-xs">
          <div>
            <label htmlFor="edit-prod-name" className="block font-semibold mb-1">Nombre Comercial *</label>
            <input
              id="edit-prod-name"
              required
              autoFocus
              value={editProdForm.name}
              onChange={(e) => setEditProdForm((f) => ({ ...f, name: e.target.value }))}
              className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2.5 py-1.5"
            />
          </div>
          <div className="grid grid-cols-2 gap-2">
            <div>
              <label htmlFor="edit-prod-lab" className="block font-semibold mb-1">Laboratorio</label>
              <select
                id="edit-prod-lab"
                value={editProdForm.laboratoryId}
                onChange={(e) => setEditProdForm((f) => ({ ...f, laboratoryId: Number(e.target.value) }))}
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
              <label htmlFor="edit-prod-ta" className="block font-semibold mb-1">Acción Terapéutica</label>
              <select
                id="edit-prod-ta"
                value={editProdForm.therapeuticActionId}
                onChange={(e) => setEditProdForm((f) => ({ ...f, therapeuticActionId: Number(e.target.value) }))}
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
          </div>
          <div className="grid grid-cols-3 gap-2">
            <div>
              <label htmlFor="edit-prod-desc" className="block font-semibold mb-1">Desc. Máx (%)</label>
              <input
                id="edit-prod-desc"
                type="number"
                step="0.5"
                min="0"
                max="100"
                value={editProdForm.maxDiscountPct}
                onChange={(e) => setEditProdForm((f) => ({ ...f, maxDiscountPct: e.target.value }))}
                className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2 py-1.5"
              />
            </div>
            <div>
              <label htmlFor="edit-prod-inc" className="block font-semibold mb-1">Incentivo (S/)</label>
              <input
                id="edit-prod-inc"
                type="number"
                step="0.10"
                min="0"
                value={editProdForm.incentivePerPack}
                onChange={(e) => setEditProdForm((f) => ({ ...f, incentivePerPack: e.target.value }))}
                className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2 py-1.5"
              />
            </div>
            <div>
              <label htmlFor="edit-prod-min" className="block font-semibold mb-1">Stock Mínimo</label>
              <input
                id="edit-prod-min"
                type="number"
                min="0"
                value={editProdForm.minStock}
                onChange={(e) => setEditProdForm((f) => ({ ...f, minStock: e.target.value }))}
                className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2 py-1.5"
              />
            </div>
          </div>
          <div className="grid grid-cols-3 gap-2">
            <div>
              <label htmlFor="edit-prod-shelf" className="block font-semibold mb-1">Ubicación Anaquel</label>
              <input
                id="edit-prod-shelf"
                value={editProdForm.shelfLocation}
                onChange={(e) => setEditProdForm((f) => ({ ...f, shelfLocation: e.target.value }))}
                className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2 py-1.5"
              />
            </div>
            <div>
              <label htmlFor="edit-prod-san" className="block font-semibold mb-1">Reg. Sanitario DIGEMID</label>
              <input
                id="edit-prod-san"
                value={editProdForm.sanitaryRegistration}
                onChange={(e) => setEditProdForm((f) => ({ ...f, sanitaryRegistration: e.target.value }))}
                className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2 py-1.5"
              />
            </div>
            <div>
              <label htmlFor="edit-prod-digemid" className="block font-semibold mb-1">Cód. DIGEMID (OPPF)</label>
              <input
                id="edit-prod-digemid"
                maxLength={20}
                value={editProdForm.digemidCode}
                onChange={(e) => setEditProdForm((f) => ({ ...f, digemidCode: e.target.value }))}
                placeholder="Ej. 012345"
                className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2 py-1.5 font-mono"
              />
            </div>
          </div>
          <div className="flex flex-wrap items-center gap-4 pt-1">
            <label className="inline-flex items-center gap-1.5 cursor-pointer">
              <input
                type="checkbox"
                checked={editProdForm.allowFraction}
                onChange={(e) => setEditProdForm((f) => ({ ...f, allowFraction: e.target.checked }))}
              />
              Venta Fraccionable
            </label>
            <label className="inline-flex items-center gap-1.5 cursor-pointer">
              <input
                type="checkbox"
                checked={editProdForm.isPsychotropic}
                onChange={(e) => setEditProdForm((f) => ({ ...f, isPsychotropic: e.target.checked }))}
              />
              Psicotrópico (DIGEMID)
            </label>
            <label className="inline-flex items-center gap-1.5 cursor-pointer">
              <input
                type="checkbox"
                checked={editProdForm.requiresPrescription}
                onChange={(e) => setEditProdForm((f) => ({ ...f, requiresPrescription: e.target.checked }))}
              />
              Requiere Receta
            </label>
          </div>
          <div className="flex justify-end gap-2 pt-2 border-t border-slate-200 dark:border-slate-700">
            <button
              type="button"
              onClick={() => setEditProdModalOpen(false)}
              className="rounded-lg border border-slate-300 dark:border-slate-700 px-3 py-1.5 font-semibold"
            >
              Cancelar
            </button>
            <button
              type="submit"
              disabled={savingProduct}
              className="rounded-lg bg-brand-600 hover:bg-brand-700 text-white font-bold px-4 py-1.5 disabled:opacity-50"
            >
              {savingProduct ? 'Guardando...' : 'Guardar Cambios'}
            </button>
          </div>
        </form>
      </Modal>

      <Modal
        open={addPresModalOpen}
        onClose={() => setAddPresModalOpen(false)}
        title={`Agregar Presentación — ${product.sku}`}
        subtitle={`Unidad base del producto: ${product.baseUnitCode}`}
        maxWidth="max-w-md"
      >
        <form onSubmit={handleAddPresentation} className="space-y-3 text-xs">
          <div>
            <label htmlFor="add-pres-unit" className="block font-semibold mb-1">Unidad de Presentación *</label>
            <select
              id="add-pres-unit"
              value={newPresForm.unitId}
              onChange={(e) => setNewPresForm((f) => ({ ...f, unitId: Number(e.target.value) }))}
              className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2.5 py-1.5"
            >
              {masters.units.map((u: any) => {
                const alreadyExists = product.presentations.some((pr) => pr.unitId === u.id);
                return (
                  <option key={u.id} value={u.id} disabled={alreadyExists}>
                    {u.name} ({u.code}){alreadyExists ? ' — ya registrada' : ''}
                  </option>
                );
              })}
            </select>
          </div>
          <div className="grid grid-cols-2 gap-2">
            <div>
              <label htmlFor="add-pres-factor" className="block font-semibold mb-1">
                Factor Base ({product.baseUnitCode}) *
              </label>
              <input
                id="add-pres-factor"
                type="number"
                min="1"
                step="1"
                required
                value={newPresForm.factorBase}
                onChange={(e) => setNewPresForm((f) => ({ ...f, factorBase: e.target.value }))}
                className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2.5 py-1.5 tabular-nums font-bold"
              />
            </div>
            <div>
              <label htmlFor="add-pres-price" className="block font-semibold mb-1">PVP (Inc. IGV, S/) *</label>
              <input
                id="add-pres-price"
                type="number"
                min="0"
                step="0.01"
                required
                value={newPresForm.priceInclIgv}
                onChange={(e) => setNewPresForm((f) => ({ ...f, priceInclIgv: e.target.value }))}
                className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2.5 py-1.5 tabular-nums font-bold"
              />
            </div>
          </div>
          <div>
            <label htmlFor="add-pres-barcode" className="block font-semibold mb-1">Código de Barras (opcional)</label>
            <input
              id="add-pres-barcode"
              value={newPresForm.barcode}
              onChange={(e) => setNewPresForm((f) => ({ ...f, barcode: e.target.value }))}
              placeholder="Ej. 7750000123456"
              className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2.5 py-1.5 font-mono"
            />
          </div>
          <label className="inline-flex items-center gap-2 font-semibold cursor-pointer">
            <input
              type="checkbox"
              checked={newPresForm.isDefaultSale}
              onChange={(e) => setNewPresForm((f) => ({ ...f, isDefaultSale: e.target.checked }))}
            />
            Marcar como presentación predeterminada en POS
          </label>
          <div className="flex justify-end gap-2 pt-2 border-t border-slate-200 dark:border-slate-700">
            <button
              type="button"
              onClick={() => setAddPresModalOpen(false)}
              className="rounded-lg border border-slate-300 dark:border-slate-700 px-3 py-1.5 font-semibold"
            >
              Cancelar
            </button>
            <button
              type="submit"
              disabled={savingNewPres}
              className="rounded-lg bg-brand-600 hover:bg-brand-700 text-white font-bold px-4 py-1.5 disabled:opacity-50"
            >
              {savingNewPres ? 'Guardando...' : 'Agregar Presentación'}
            </button>
          </div>
        </form>
      </Modal>
    </div>
  );
}
