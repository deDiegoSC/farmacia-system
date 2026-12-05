import React, { useCallback, useEffect, useState } from 'react';
import { Banknote, Ban, Plus, Trash2 } from 'lucide-react';
import { formatDatePE, formatPEN, Modal } from '../../components/ui/DesignSystem';
import { useAppShared } from '../../core/context/AppSharedContext';
import { MdiModuleProps } from '../../core/mdi/types';
import { useMdiWindow } from '../../core/mdi/WindowManagerContext';
import { parseJsonSafe } from '../../core/utils/uuid';
import { Product } from '../../types/pharmacy';

interface DraftPurchaseItem {
  key: string;
  productId: number;
  productName: string;
  presentationId: number;
  presentationLabel: string;
  lotCode: string;
  expirationDate: string;
  quantityPurchased: number;
  quantityBonus: number;
  unitPrice: number;
  discount1Pct: number;
  discount2Pct: number;
}

export default function PurchasesModule({ windowId }: MdiModuleProps) {
  const { warehouseId, currentUser, masters, dataVersion, broadcastDataChange, notify, hasPermission } = useAppShared();
  const { setDirty, setMeta } = useMdiWindow(windowId);
  const canManage = hasPermission('PURCHASES_MANAGE');

  const [subTab, setSubTab] = useState<'PURCHASES' | 'PAYABLES'>('PURCHASES');
  const [products, setProducts] = useState<Product[]>([]);
  const [purchases, setPurchases] = useState<any[]>([]);
  const [payables, setPayables] = useState<any[]>([]);
  const [payableFilter, setPayableFilter] = useState<string>('OPEN');

  const [supplierId, setSupplierId] = useState<number>(1);
  const [docType, setDocType] = useState<string>('FACTURA');
  const [series, setSeries] = useState<string>('F001');
  const [number, setNumber] = useState<string>('000501');
  const [issueDate, setIssueDate] = useState<string>(() => new Date().toISOString().slice(0, 10));
  const [currency, setCurrency] = useState<string>('PEN');
  const [exchangeRate, setExchangeRate] = useState<string>('1.000');
  const [isCredit, setIsCredit] = useState<boolean>(false);

  const [draftProductId, setDraftProductId] = useState<number>(0);
  const [draftPresentationId, setDraftPresentationId] = useState<number>(0);
  const [draftLotCode, setDraftLotCode] = useState<string>('LOT-2026-A');
  const [draftExpDate, setDraftExpDate] = useState<string>('2027-06-30');
  const [draftQty, setDraftQty] = useState<string>('10');
  const [draftBonus, setDraftBonus] = useState<string>('0');
  const [draftUnitPrice, setDraftUnitPrice] = useState<string>('14.50');
  const [draftDisc1, setDraftDisc1] = useState<string>('0');
  const [draftDisc2, setDraftDisc2] = useState<string>('0');

  const [items, setItems] = useState<DraftPurchaseItem[]>([]);
  const [submitting, setSubmitting] = useState<boolean>(false);

  const [voidTarget, setVoidTarget] = useState<any | null>(null);
  const [voidPin, setVoidPin] = useState<string>('');
  const [voiding, setVoiding] = useState<boolean>(false);

  const [payTarget, setPayTarget] = useState<any | null>(null);
  const [payAmount, setPayAmount] = useState<string>('');
  const [payMethod, setPayMethod] = useState<string>('TRANSFER');
  const [payRef, setPayRef] = useState<string>('');
  const [paying, setPaying] = useState<boolean>(false);

  const loadData = useCallback(async () => {
    try {
      const [prodRes, purRes, payRes] = await Promise.all([
        fetch(`/api/catalog/products?q=&warehouseId=${warehouseId}`),
        fetch('/api/purchases'),
        fetch(`/api/purchases/payables${payableFilter ? `?status=${payableFilter}` : ''}`),
      ]);
      if (prodRes.ok) {
        const list: Product[] = await prodRes.json();
        setProducts(list);
        if (list.length > 0 && draftProductId === 0) {
          setDraftProductId(list[0].id);
          setDraftPresentationId(list[0].presentations[0]?.id || 0);
        }
      }
      if (purRes.ok) {
        setPurchases(await purRes.json());
      }
      if (payRes.ok) {
        setPayables(await payRes.json());
      }
    } catch {
      notify('err', 'No se pudo cargar datos de compras');
    }
  }, [warehouseId, payableFilter, draftProductId, notify]);

  useEffect(() => {
    loadData();
  }, [loadData, dataVersion]);

  useEffect(() => {
    if (masters.suppliers?.length > 0 && !masters.suppliers.some((s: any) => s.id === supplierId)) {
      setSupplierId(masters.suppliers[0].id);
    }
  }, [masters.suppliers, supplierId]);

  useEffect(() => {
    setDirty(items.length > 0);
    setMeta({ subtitle: `${docType} ${series}-${number} (${items.length} ítems)` });
  }, [items.length, docType, series, number, setDirty, setMeta]);

  const selectedProduct = products.find((p) => p.id === draftProductId);
  const selectedPresentation = selectedProduct?.presentations.find((pr) => pr.id === draftPresentationId);

  const calcNetSubtotal = (it: Pick<DraftPurchaseItem, 'quantityPurchased' | 'unitPrice' | 'discount1Pct' | 'discount2Pct'>) => {
    const gross = it.quantityPurchased * it.unitPrice;
    return gross * (1 - it.discount1Pct / 100) * (1 - it.discount2Pct / 100);
  };

  const handleAddDraftItem = () => {
    if (!selectedProduct || !selectedPresentation) {
      notify('err', 'Seleccione producto y presentación');
      return;
    }
    const qty = Number(draftQty);
    const bonus = Number(draftBonus || 0);
    const price = Number(draftUnitPrice);
    const d1 = Number(draftDisc1 || 0);
    const d2 = Number(draftDisc2 || 0);
    if (!draftLotCode.trim() || !draftExpDate || qty <= 0 || price < 0) {
      notify('err', 'Complete lote, vencimiento, cantidad positiva y precio válido');
      return;
    }
    setItems((prev) => [
      ...prev,
      {
        key: `${Date.now()}-${Math.random()}`,
        productId: selectedProduct.id,
        productName: `${selectedProduct.sku} · ${selectedProduct.name}`,
        presentationId: selectedPresentation.id,
        presentationLabel: `${selectedPresentation.unitName} (×${selectedPresentation.factorBase})`,
        lotCode: draftLotCode.trim(),
        expirationDate: draftExpDate,
        quantityPurchased: qty,
        quantityBonus: bonus,
        unitPrice: price,
        discount1Pct: d1,
        discount2Pct: d2,
      },
    ]);
  };

  const totalDraft = items.reduce((acc, it) => acc + calcNetSubtotal(it), 0);

  const handleRegisterPurchase = async (e: React.FormEvent) => {
    e.preventDefault();
    if (items.length === 0) {
      notify('err', 'Agregue al menos un ítem a la compra');
      return;
    }
    setSubmitting(true);
    try {
      const res = await fetch('/api/purchases', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          warehouseId,
          supplierId,
          docType,
          series: series.trim(),
          number: number.trim(),
          issueDate,
          currency,
          exchangeRate: currency === 'USD' ? Number(exchangeRate || 1) : 1,
          userId: currentUser?.id || 1,
          isCredit,
          items: items.map((it) => ({
            productId: it.productId,
            presentationId: it.presentationId,
            lotCode: it.lotCode,
            expirationDate: it.expirationDate,
            quantityPurchased: it.quantityPurchased,
            quantityBonus: it.quantityBonus,
            unitPrice: it.unitPrice,
            discount1Pct: it.discount1Pct,
            discount2Pct: it.discount2Pct,
          })),
        }),
      });
      const data = await parseJsonSafe(res);
      if (!res.ok) {
        notify('err', data.message || 'No se pudo registrar la compra');
        return;
      }
      notify('ok', `Compra ${series}-${number} registrada (#${data.id || 'OK'}) con recálculo de COSP`);
      setItems([]);
      setNumber((prev) => String(Number(prev || 0) + 1).padStart(6, '0'));
      broadcastDataChange();
      loadData();
    } catch {
      notify('err', 'Error de conexión al registrar compra');
    } finally {
      setSubmitting(false);
    }
  };

  const handleConfirmVoid = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!voidTarget) return;
    setVoiding(true);
    try {
      const res = await fetch(`/api/purchases/${voidTarget.id}/void`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ supervisorPin: voidPin }),
      });
      const data = await parseJsonSafe(res);
      if (!res.ok) {
        notify('err', data.message || 'No se pudo anular la compra');
        return;
      }
      notify('ok', `Compra ${voidTarget.series}-${voidTarget.number} anulada y COSP recalculado`);
      setVoidTarget(null);
      setVoidPin('');
      broadcastDataChange();
      loadData();
    } catch {
      notify('err', 'Error de conexión al anular compra');
    } finally {
      setVoiding(false);
    }
  };

  const handleConfirmPayable = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!payTarget) return;
    const numeric = Number(payAmount);
    if (!Number.isFinite(numeric) || numeric <= 0) {
      notify('err', 'Ingrese un monto válido mayor a 0');
      return;
    }
    setPaying(true);
    try {
      const res = await fetch(`/api/purchases/payables/${payTarget.id}/payments`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          amount: numeric,
          paymentMethod: payMethod,
          referenceCode: payRef.trim() || null,
        }),
      });
      const data = await parseJsonSafe(res);
      if (!res.ok) {
        notify('err', data.message || 'No se pudo registrar el abono CxP');
        return;
      }
      notify('ok', `Pago aplicado. Saldo restante: ${formatPEN(data.newBalance ?? 0)}`);
      setPayTarget(null);
      setPayRef('');
      broadcastDataChange();
      loadData();
    } catch {
      notify('err', 'Error de conexión al registrar abono CxP');
    } finally {
      setPaying(false);
    }
  };

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex gap-2">
          <button
            type="button"
            onClick={() => setSubTab('PURCHASES')}
            className={`px-3 py-1.5 rounded-lg text-xs font-bold border ${
              subTab === 'PURCHASES'
                ? 'bg-brand-600 text-white border-brand-600'
                : 'bg-white dark:bg-slate-900 border-slate-300 dark:border-slate-700'
            }`}
          >
            Ingreso de Compras (COSP &amp; Kardex)
          </button>
          <button
            type="button"
            onClick={() => setSubTab('PAYABLES')}
            className={`px-3 py-1.5 rounded-lg text-xs font-bold border ${
              subTab === 'PAYABLES'
                ? 'bg-brand-600 text-white border-brand-600'
                : 'bg-white dark:bg-slate-900 border-slate-300 dark:border-slate-700'
            }`}
          >
            Cuentas por Pagar ({payables.filter((p) => p.status === 'OPEN').length})
          </button>
        </div>
      </div>

      {subTab === 'PURCHASES' ? (
        <div className="grid grid-cols-1 xl:grid-cols-12 gap-4">
          <div className="xl:col-span-6 bg-white dark:bg-slate-900 border border-slate-200 dark:border-slate-800 rounded-xl p-4 shadow-sm space-y-3">
            <h2 className="text-sm font-bold text-slate-900 dark:text-white">
              Registro Multi-Ítem de Compra a Proveedor
            </h2>
            <form onSubmit={handleRegisterPurchase} className="space-y-3 text-xs">
              <div className="grid grid-cols-2 md:grid-cols-4 gap-2">
                <div className="col-span-2">
                  <label className="block font-semibold mb-1">Proveedor</label>
                  <select
                    value={supplierId}
                    onChange={(e) => setSupplierId(Number(e.target.value))}
                    className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-800 px-2 py-1.5"
                  >
                    {masters.suppliers?.map((s: any) => (
                      <option key={s.id} value={s.id}>
                        {s.business_name} ({s.payment_terms_days || 0}d)
                      </option>
                    ))}
                  </select>
                </div>
                <div>
                  <label className="block font-semibold mb-1">Comprobante</label>
                  <select
                    value={docType}
                    onChange={(e) => setDocType(e.target.value)}
                    className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-800 px-2 py-1.5"
                  >
                    <option value="FACTURA">FACTURA</option>
                    <option value="BOLETA">BOLETA</option>
                    <option value="GUIA">GUÍA REMISIÓN</option>
                  </select>
                </div>
                <div>
                  <label className="block font-semibold mb-1">Emisión</label>
                  <input
                    type="date"
                    value={issueDate}
                    onChange={(e) => setIssueDate(e.target.value)}
                    className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-800 px-2 py-1.5"
                  />
                </div>
              </div>

              <div className="grid grid-cols-4 gap-2 items-end">
                <div>
                  <label className="block font-semibold mb-1">Serie</label>
                  <input
                    value={series}
                    onChange={(e) => setSeries(e.target.value)}
                    className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-800 px-2 py-1.5"
                  />
                </div>
                <div>
                  <label className="block font-semibold mb-1">Número</label>
                  <input
                    value={number}
                    onChange={(e) => setNumber(e.target.value)}
                    className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-800 px-2 py-1.5"
                  />
                </div>
                <div>
                  <label className="block font-semibold mb-1">Moneda / TC</label>
                  <div className="flex gap-1">
                    <select
                      value={currency}
                      onChange={(e) => setCurrency(e.target.value)}
                      className="rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-800 px-1.5 py-1.5"
                    >
                      <option value="PEN">PEN</option>
                      <option value="USD">USD</option>
                    </select>
                    {currency === 'USD' && (
                      <input
                        type="number"
                        step="0.001"
                        value={exchangeRate}
                        onChange={(e) => setExchangeRate(e.target.value)}
                        className="w-20 rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-800 px-1.5 py-1.5"
                      />
                    )}
                  </div>
                </div>
                <label className="inline-flex items-center gap-1.5 pb-1.5 cursor-pointer font-semibold">
                  <input
                    type="checkbox"
                    checked={isCredit}
                    onChange={(e) => setIsCredit(e.target.checked)}
                  />
                  Compra al Crédito (CxP)
                </label>
              </div>

              <div className="rounded-lg border border-slate-200 dark:border-slate-700 bg-slate-50/70 dark:bg-slate-800/40 p-2.5 space-y-2">
                <div className="font-bold text-slate-700 dark:text-slate-200">Agregar Ítem a la Factura</div>
                <div className="grid grid-cols-2 gap-2">
                  <select
                    value={draftProductId}
                    onChange={(e) => {
                      const pid = Number(e.target.value);
                      setDraftProductId(pid);
                      const prod = products.find((p) => p.id === pid);
                      setDraftPresentationId(prod?.presentations[0]?.id || 0);
                    }}
                    className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-800 px-2 py-1.5"
                  >
                    {products.map((p) => (
                      <option key={p.id} value={p.id}>
                        {p.sku} · {p.name}
                      </option>
                    ))}
                  </select>
                  <select
                    value={draftPresentationId}
                    onChange={(e) => setDraftPresentationId(Number(e.target.value))}
                    className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-800 px-2 py-1.5"
                  >
                    {selectedProduct?.presentations.map((pr) => (
                      <option key={pr.id} value={pr.id}>
                        {pr.unitName} (×{pr.factorBase})
                      </option>
                    ))}
                  </select>
                </div>
                <div className="grid grid-cols-6 gap-1.5 items-end">
                  <div>
                    <label className="block text-[10px] text-slate-500">Lote</label>
                    <input
                      value={draftLotCode}
                      onChange={(e) => setDraftLotCode(e.target.value)}
                      className="w-full rounded border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-800 px-1.5 py-1"
                    />
                  </div>
                  <div>
                    <label className="block text-[10px] text-slate-500">Vencimiento</label>
                    <input
                      type="date"
                      value={draftExpDate}
                      onChange={(e) => setDraftExpDate(e.target.value)}
                      className="w-full rounded border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-800 px-1 py-1"
                    />
                  </div>
                  <div>
                    <label className="block text-[10px] text-slate-500">Cant.</label>
                    <input
                      type="number"
                      min="1"
                      value={draftQty}
                      onChange={(e) => setDraftQty(e.target.value)}
                      className="w-full rounded border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-800 px-1.5 py-1"
                    />
                  </div>
                  <div>
                    <label className="block text-[10px] text-slate-500">Bonif.</label>
                    <input
                      type="number"
                      min="0"
                      value={draftBonus}
                      onChange={(e) => setDraftBonus(e.target.value)}
                      className="w-full rounded border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-800 px-1.5 py-1"
                    />
                  </div>
                  <div>
                    <label className="block text-[10px] text-slate-500">P.Unit ({currency})</label>
                    <input
                      type="number"
                      step="0.01"
                      min="0"
                      value={draftUnitPrice}
                      onChange={(e) => setDraftUnitPrice(e.target.value)}
                      className="w-full rounded border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-800 px-1.5 py-1"
                    />
                  </div>
                  <div className="flex gap-1">
                    <div className="w-1/2">
                      <label className="block text-[10px] text-slate-500">D1%</label>
                      <input
                        type="number"
                        step="0.1"
                        min="0"
                        value={draftDisc1}
                        onChange={(e) => setDraftDisc1(e.target.value)}
                        className="w-full rounded border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-800 px-1 py-1"
                      />
                    </div>
                    <div className="w-1/2">
                      <label className="block text-[10px] text-slate-500">D2%</label>
                      <input
                        type="number"
                        step="0.1"
                        min="0"
                        value={draftDisc2}
                        onChange={(e) => setDraftDisc2(e.target.value)}
                        className="w-full rounded border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-800 px-1 py-1"
                      />
                    </div>
                  </div>
                </div>
                <button
                  type="button"
                  onClick={handleAddDraftItem}
                  className="inline-flex items-center gap-1 rounded-lg bg-slate-800 dark:bg-slate-700 text-white px-3 py-1 font-bold hover:bg-slate-900"
                >
                  <Plus className="w-3.5 h-3.5" /> Agregar ítem
                </button>
              </div>

              {items.length > 0 && (
                <div className="rounded-lg border border-slate-200 dark:border-slate-700 overflow-x-auto">
                  <table className="w-full text-[11px]">
                    <thead className="bg-slate-100 dark:bg-slate-800 text-slate-600 dark:text-slate-300">
                      <tr>
                        <th className="py-1.5 px-2 text-left">Producto / Lote</th>
                        <th className="py-1.5 px-2 text-right">Cant/Bon</th>
                        <th className="py-1.5 px-2 text-right">D1/D2</th>
                        <th className="py-1.5 px-2 text-right">Subtotal</th>
                        <th className="py-1.5 px-2"></th>
                      </tr>
                    </thead>
                    <tbody className="divide-y divide-slate-200 dark:divide-slate-700">
                      {items.map((it) => (
                        <tr key={it.key}>
                          <td className="py-1 px-2">
                            <div className="font-semibold">{it.productName}</div>
                            <div className="text-[10px] text-slate-500">
                              {it.presentationLabel} · Lote {it.lotCode} ({it.expirationDate})
                            </div>
                          </td>
                          <td className="py-1 px-2 text-right tabular-nums">
                            {it.quantityPurchased} {it.quantityBonus > 0 ? `+${it.quantityBonus}` : ''}
                          </td>
                          <td className="py-1 px-2 text-right tabular-nums">
                            {it.discount1Pct}%/{it.discount2Pct}%
                          </td>
                          <td className="py-1 px-2 text-right font-bold tabular-nums">
                            {currency} {calcNetSubtotal(it).toFixed(2)}
                          </td>
                          <td className="py-1 px-2 text-right">
                            <button
                              type="button"
                              onClick={() => setItems((prev) => prev.filter((x) => x.key !== it.key))}
                              className="text-rose-600 hover:text-rose-700"
                            >
                              <Trash2 className="w-3.5 h-3.5" />
                            </button>
                          </td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              )}

              <div className="flex items-center justify-between pt-1">
                <div className="text-xs font-bold">
                  Total Compra: {currency} {totalDraft.toFixed(2)}
                  {currency === 'USD' && (
                    <span className="ml-2 text-slate-500">
                      (≈ {formatPEN(totalDraft * Number(exchangeRate || 1))})
                    </span>
                  )}
                </div>
                {canManage && (
                  <button
                    type="submit"
                    disabled={submitting || items.length === 0}
                    className="rounded-lg bg-emerald-600 px-4 py-2 font-bold text-white hover:bg-emerald-700 disabled:opacity-50"
                  >
                    {submitting ? 'Registrando...' : 'Registrar Compra'}
                  </button>
                )}
              </div>
            </form>
          </div>

          <div className="xl:col-span-6 bg-white dark:bg-slate-900 border border-slate-200 dark:border-slate-800 rounded-xl p-4 shadow-sm space-y-3">
            <h2 className="text-sm font-bold text-slate-900 dark:text-white">
              Historial de Compras Registradas
            </h2>
            <div className="max-h-[470px] overflow-y-auto">
              <table className="w-full text-xs">
                <thead className="bg-slate-50 dark:bg-slate-800/70 text-slate-500">
                  <tr>
                    <th className="py-2 px-2 text-left">Documento</th>
                    <th className="py-2 px-2 text-left">Proveedor / Detalle</th>
                    <th className="py-2 px-2 text-right">Total</th>
                    <th className="py-2 px-2 text-center">Estado</th>
                    <th className="py-2 px-2 text-right">Acción</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-200 dark:divide-slate-800">
                  {purchases.map((pu) => (
                    <tr key={pu.id}>
                      <td className="py-2 px-2 whitespace-nowrap">
                        <div className="font-bold">
                          {pu.doc_type} {pu.series}-{pu.number}
                        </div>
                        <div className="text-[10px] text-slate-500">{formatDatePE(pu.issue_date)}</div>
                      </td>
                      <td className="py-2 px-2">
                        <div className="font-semibold">{pu.supplier_name}</div>
                        <div className="text-[10px] text-slate-500">{pu.items_summary}</div>
                      </td>
                      <td className="py-2 px-2 text-right font-bold tabular-nums whitespace-nowrap">
                        {pu.currency} {Number(pu.total || 0).toFixed(2)}
                      </td>
                      <td className="py-2 px-2 text-center">
                        <span
                          className={`px-2 py-0.5 rounded-full text-[10px] font-bold ${
                            pu.status === 'VOIDED'
                              ? 'bg-rose-100 text-rose-700'
                              : 'bg-emerald-100 text-emerald-700'
                          }`}
                        >
                          {pu.status}
                        </span>
                      </td>
                      <td className="py-2 px-2 text-right">
                        {canManage && pu.status === 'CONFIRMED' && (
                          <button
                            type="button"
                            onClick={() => {
                              setVoidTarget(pu);
                              setVoidPin('');
                            }}
                            className="inline-flex items-center gap-1 rounded border border-rose-300 text-rose-700 px-2 py-0.5 text-[11px] font-bold hover:bg-rose-50"
                          >
                            <Ban className="w-3 h-3" /> Anular
                          </button>
                        )}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </div>
        </div>
      ) : (
        <div className="bg-white dark:bg-slate-900 border border-slate-200 dark:border-slate-800 rounded-xl p-4 shadow-sm space-y-3">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <h2 className="text-sm font-bold text-slate-900 dark:text-white">
              Cuentas por Pagar a Proveedores (CxP)
            </h2>
            <select
              value={payableFilter}
              onChange={(e) => setPayableFilter(e.target.value)}
              className="rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-800 px-2.5 py-1 text-xs font-semibold"
            >
              <option value="OPEN">Pendientes / Parciales (OPEN)</option>
              <option value="PAID">Pagadas (PAID)</option>
              <option value="VOIDED">Anuladas (VOIDED)</option>
              <option value="">Todas</option>
            </select>
          </div>
          <div className="overflow-x-auto">
            <table className="w-full text-xs">
              <thead className="bg-slate-50 dark:bg-slate-800/70 text-slate-500">
                <tr>
                  <th className="py-2 px-2 text-left">Proveedor</th>
                  <th className="py-2 px-2 text-left">Documento</th>
                  <th className="py-2 px-2 text-left">Vencimiento</th>
                  <th className="py-2 px-2 text-right">Original</th>
                  <th className="py-2 px-2 text-right">Saldo</th>
                  <th className="py-2 px-2 text-center">Estado</th>
                  <th className="py-2 px-2 text-right">Acción</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-200 dark:divide-slate-800">
                {payables.map((pay) => (
                  <tr key={pay.id}>
                    <td className="py-2 px-2">
                      <div className="font-semibold">{pay.supplier_name}</div>
                      <div className="text-[10px] text-slate-500">RUC {pay.supplier_ruc}</div>
                    </td>
                    <td className="py-2 px-2 font-mono">{pay.document_number}</td>
                    <td className="py-2 px-2">{formatDatePE(pay.due_date)}</td>
                    <td className="py-2 px-2 text-right tabular-nums">{formatPEN(pay.original_amount)}</td>
                    <td className="py-2 px-2 text-right font-extrabold tabular-nums text-amber-700 dark:text-amber-400">
                      {formatPEN(pay.balance)}
                    </td>
                    <td className="py-2 px-2 text-center">
                      <span
                        className={`px-2 py-0.5 rounded-full text-[10px] font-bold ${
                          pay.status === 'PAID'
                            ? 'bg-emerald-100 text-emerald-700'
                            : pay.status === 'VOIDED'
                            ? 'bg-rose-100 text-rose-700'
                            : 'bg-amber-100 text-amber-800'
                        }`}
                      >
                        {pay.status}
                      </span>
                    </td>
                    <td className="py-2 px-2 text-right">
                      {canManage && pay.status === 'OPEN' && Number(pay.balance) > 0 && (
                        <button
                          type="button"
                          onClick={() => {
                            setPayTarget(pay);
                            setPayAmount(String(pay.balance));
                            setPayMethod('TRANSFER');
                            setPayRef('');
                          }}
                          className="inline-flex items-center gap-1 rounded bg-emerald-600 text-white px-2.5 py-1 text-[11px] font-bold hover:bg-emerald-700"
                        >
                          <Banknote className="w-3 h-3" /> Registrar Pago
                        </button>
                      )}
                    </td>
                  </tr>
                ))}
                {payables.length === 0 && (
                  <tr>
                    <td colSpan={7} className="py-6 text-center text-slate-500">
                      No hay cuentas por pagar para el filtro seleccionado.
                    </td>
                  </tr>
                )}
              </tbody>
            </table>
          </div>
        </div>
      )}

      <Modal
        open={!!voidTarget}
        onClose={() => setVoidTarget(null)}
        title="Anular Compra con PIN de Supervisor"
        maxWidth="max-w-sm"
      >
        <form onSubmit={handleConfirmVoid} className="space-y-3 text-xs">
          <p className="text-slate-600 dark:text-slate-300">
            Se revertirá el stock del lote y se recalculará el COSP desde el Kardex para{' '}
            <strong>
              {voidTarget?.series}-{voidTarget?.number}
            </strong>
            .
          </p>
          <div>
            <label className="block font-semibold mb-1">PIN de Supervisor</label>
            <input
              type="password"
              required
              autoFocus
              value={voidPin}
              onChange={(e) => setVoidPin(e.target.value)}
              placeholder="••••"
              className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-3 py-2"
            />
          </div>
          <div className="flex justify-end gap-2">
            <button
              type="button"
              onClick={() => setVoidTarget(null)}
              className="rounded-lg border border-slate-300 px-3 py-1.5 font-semibold"
            >
              Cancelar
            </button>
            <button
              type="submit"
              disabled={voiding}
              className="rounded-lg bg-rose-600 px-4 py-1.5 font-bold text-white hover:bg-rose-700 disabled:opacity-50"
            >
              {voiding ? 'Anulando...' : 'Confirmar Anulación'}
            </button>
          </div>
        </form>
      </Modal>

      <Modal
        open={!!payTarget}
        onClose={() => setPayTarget(null)}
        title={`Registrar Pago CxP — ${payTarget?.document_number || ''}`}
        maxWidth="max-w-sm"
      >
        <form onSubmit={handleConfirmPayable} className="space-y-3 text-xs">
          <p className="text-slate-500">
            Proveedor: <strong className="text-slate-900 dark:text-white">{payTarget?.supplier_name}</strong> · Saldo:{' '}
            <strong>{formatPEN(payTarget?.balance || 0)}</strong>
          </p>
          <div>
            <label className="block font-semibold mb-1">Monto a Pagar (S/)</label>
            <input
              type="number"
              step="0.01"
              min="0.01"
              max={payTarget?.balance}
              required
              value={payAmount}
              onChange={(e) => setPayAmount(e.target.value)}
              className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-3 py-2 font-bold"
            />
          </div>
          <div>
            <label className="block font-semibold mb-1">Método de Pago</label>
            <select
              value={payMethod}
              onChange={(e) => setPayMethod(e.target.value)}
              className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-3 py-2"
            >
              <option value="TRANSFER">Transferencia Bancaria</option>
              <option value="CASH">Efectivo</option>
              <option value="YAPE">Yape</option>
              <option value="PLIN">Plin</option>
              <option value="CARD_POS">Tarjeta</option>
            </select>
          </div>
          <div>
            <label className="block font-semibold mb-1">N° Operación / Referencia</label>
            <input
              value={payRef}
              onChange={(e) => setPayRef(e.target.value)}
              placeholder="OP-001928"
              className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-3 py-2"
            />
          </div>
          <div className="flex justify-end gap-2">
            <button
              type="button"
              onClick={() => setPayTarget(null)}
              className="rounded-lg border border-slate-300 px-3 py-1.5 font-semibold"
            >
              Cancelar
            </button>
            <button
              type="submit"
              disabled={paying}
              className="rounded-lg bg-emerald-600 px-4 py-1.5 font-bold text-white hover:bg-emerald-700 disabled:opacity-50"
            >
              {paying ? 'Procesando...' : 'Aplicar Pago'}
            </button>
          </div>
        </form>
      </Modal>
    </div>
  );
}
