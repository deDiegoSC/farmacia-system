import React, { useCallback, useEffect, useState } from 'react';
import { Edit3, Loader2, Plus, Search, Truck } from 'lucide-react';
import { Modal, StatusBadge } from '../../../components/ui/DesignSystem';
import { useAppShared } from '../../../core/context/AppSharedContext';
import { lookupRuc } from '../../../core/utils/documentLookup';
import { parseJsonSafe } from '../../../core/utils/uuid';

export default function SuppliersAdminPanel() {
  const { notify, broadcastDataChange } = useAppShared();
  const [suppliers, setSuppliers] = useState<any[]>([]);
  const [modalOpen, setModalOpen] = useState<boolean>(false);
  const [editing, setEditing] = useState<any | null>(null);
  const [saving, setSaving] = useState<boolean>(false);
  const [lookingUpRuc, setLookingUpRuc] = useState<boolean>(false);
  const [form, setForm] = useState({
    ruc: '',
    businessName: '',
    contactName: '',
    phone: '',
    email: '',
    address: '',
    paymentTermsDays: '30',
    isActive: true,
  });

  const loadSuppliers = useCallback(async () => {
    try {
      const res = await fetch('/api/v1/admin/suppliers');
      if (res.ok) setSuppliers(await res.json());
    } catch {
      notify('err', 'Error al cargar proveedores.');
    }
  }, [notify]);

  useEffect(() => {
    loadSuppliers();
  }, [loadSuppliers]);

  const openNew = () => {
    setEditing(null);
    setForm({
      ruc: '',
      businessName: '',
      contactName: '',
      phone: '',
      email: '',
      address: '',
      paymentTermsDays: '30',
      isActive: true,
    });
    setModalOpen(true);
  };

  const openEdit = (s: any) => {
    setEditing(s);
    setForm({
      ruc: s.ruc || '',
      businessName: s.business_name || '',
      contactName: s.contact_name || '',
      phone: s.phone || '',
      email: s.email || '',
      address: s.address || '',
      paymentTermsDays: String(s.payment_terms_days ?? 0),
      isActive: Boolean(s.is_active),
    });
    setModalOpen(true);
  };

  const handleLookupRuc = async () => {
    const clean = form.ruc.trim();
    if (!/^\d{11}$/.test(clean)) {
      notify('err', 'Ingrese un RUC válido de 11 dígitos para consultar.');
      return;
    }
    setLookingUpRuc(true);
    try {
      const data = await lookupRuc(clean);
      setForm((f) => ({
        ...f,
        businessName: data.businessName || f.businessName,
        address: data.address || f.address,
      }));
      const cond = [data.status, data.condition].filter(Boolean).join(' / ');
      notify('ok', `SUNAT: ${data.businessName}${cond ? ` (${cond})` : ''}`);
    } catch (err: any) {
      notify('err', err?.message || 'No se pudo consultar el RUC.');
    } finally {
      setLookingUpRuc(false);
    }
  };

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setSaving(true);
    try {
      const url = editing ? `/api/v1/admin/suppliers/${editing.id}` : '/api/v1/admin/suppliers';
      const method = editing ? 'PUT' : 'POST';
      const payload = editing
        ? {
            businessName: form.businessName,
            contactName: form.contactName,
            phone: form.phone,
            email: form.email,
            address: form.address,
            paymentTermsDays: Number(form.paymentTermsDays || 0),
            isActive: form.isActive,
          }
        : {
            ruc: form.ruc,
            businessName: form.businessName,
            contactName: form.contactName,
            phone: form.phone,
            email: form.email,
            address: form.address,
            paymentTermsDays: Number(form.paymentTermsDays || 0),
          };
      const res = await fetch(url, {
        method,
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(payload),
      });
      const data = await parseJsonSafe(res);
      if (!res.ok) {
        notify('err', data.message || 'No se pudo guardar proveedor.');
        return;
      }
      notify('ok', editing ? 'Proveedor actualizado.' : 'Proveedor registrado.');
      setModalOpen(false);
      broadcastDataChange();
      loadSuppliers();
    } catch {
      notify('err', 'Error de conexión al guardar proveedor.');
    } finally {
      setSaving(false);
    }
  };

  return (
    <div className="rounded-xl border border-[var(--surface-border)] bg-white dark:bg-slate-900 p-4 space-y-3 text-xs">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h3 className="text-sm font-extrabold text-slate-900 dark:text-white flex items-center gap-1.5">
          <Truck className="w-4 h-4 text-brand-600" />
          Maestro de Proveedores / Droguerías
        </h3>
        <button
          type="button"
          onClick={openNew}
          className="inline-flex items-center gap-1 rounded-lg bg-brand-600 hover:bg-brand-700 text-white font-bold px-3 py-1.5"
        >
          <Plus className="w-3.5 h-3.5" aria-hidden="true" /> Nuevo Proveedor
        </button>
      </div>

      <div className="overflow-x-auto">
        <table className="w-full text-left border-collapse">
          <thead className="bg-slate-50 dark:bg-slate-800/70 text-slate-500">
            <tr>
              <th className="py-2 px-2">RUC</th>
              <th className="py-2 px-2">Razón Social</th>
              <th className="py-2 px-2">Contacto / Teléfono</th>
              <th className="py-2 px-2 text-right">Crédito (días)</th>
              <th className="py-2 px-2 text-center">Estado</th>
              <th className="py-2 px-2 text-right">Acción</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-200 dark:divide-slate-800">
            {suppliers.map((s) => (
              <tr key={s.id}>
                <td className="py-2 px-2 font-mono">{s.ruc}</td>
                <td className="py-2 px-2 font-bold text-slate-900 dark:text-white">{s.business_name}</td>
                <td className="py-2 px-2 text-slate-600 dark:text-slate-300">
                  {[s.contact_name, s.phone].filter(Boolean).join(' · ') || '—'}
                </td>
                <td className="py-2 px-2 text-right tabular-nums">{s.payment_terms_days}d</td>
                <td className="py-2 px-2 text-center">
                  <StatusBadge status={s.is_active ? 'ACTIVO' : 'INACTIVO'} />
                </td>
                <td className="py-2 px-2 text-right">
                  <button
                    type="button"
                    onClick={() => openEdit(s)}
                    className="inline-flex items-center gap-1 rounded border border-slate-300 dark:border-slate-700 px-2 py-0.5 font-semibold hover:bg-slate-100 dark:hover:bg-slate-800"
                  >
                    <Edit3 className="w-3 h-3" /> Editar
                  </button>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>

      <Modal
        open={modalOpen}
        onClose={() => setModalOpen(false)}
        title={editing ? `Editar Proveedor (${editing.ruc})` : 'Registrar Nuevo Proveedor'}
        maxWidth="max-w-lg"
      >
        <form onSubmit={handleSubmit} className="space-y-3 text-xs">
          <div className="grid grid-cols-3 gap-2">
            <div>
              <label className="block font-semibold mb-1">RUC (11 dígitos) *</label>
              <div className="flex gap-1">
                <input
                  value={form.ruc}
                  disabled={Boolean(editing)}
                  onChange={(e) => setForm((f) => ({ ...f, ruc: e.target.value.replace(/\D/g, '') }))}
                  required
                  maxLength={11}
                  placeholder="20100000001"
                  className="w-full min-w-0 rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2 py-1.5 font-mono disabled:opacity-60"
                />
                {!editing && (
                  <button
                    type="button"
                    onClick={handleLookupRuc}
                    disabled={lookingUpRuc || form.ruc.trim().length !== 11}
                    title="Consultar razón social y dirección en SUNAT"
                    className="shrink-0 inline-flex items-center gap-1 rounded-lg border border-brand-300 bg-brand-50 hover:bg-brand-100 text-brand-800 dark:bg-brand-950/60 dark:border-brand-700 dark:text-brand-200 px-2 py-1.5 font-bold disabled:opacity-40"
                  >
                    {lookingUpRuc ? <Loader2 className="w-3.5 h-3.5 animate-spin" /> : <Search className="w-3.5 h-3.5" />}
                  </button>
                )}
              </div>
            </div>
            <div className="col-span-2">
              <label className="block font-semibold mb-1">Razón Social *</label>
              <input
                value={form.businessName}
                onChange={(e) => setForm((f) => ({ ...f, businessName: e.target.value }))}
                required
                className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2.5 py-1.5"
              />
            </div>
          </div>
          <div className="grid grid-cols-3 gap-2">
            <div>
              <label className="block font-semibold mb-1">Contacto</label>
              <input
                value={form.contactName}
                onChange={(e) => setForm((f) => ({ ...f, contactName: e.target.value }))}
                className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2.5 py-1.5"
              />
            </div>
            <div>
              <label className="block font-semibold mb-1">Teléfono</label>
              <input
                value={form.phone}
                onChange={(e) => setForm((f) => ({ ...f, phone: e.target.value }))}
                className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2.5 py-1.5"
              />
            </div>
            <div>
              <label className="block font-semibold mb-1">Días Crédito CxP</label>
              <input
                type="number"
                min={0}
                value={form.paymentTermsDays}
                onChange={(e) => setForm((f) => ({ ...f, paymentTermsDays: e.target.value }))}
                className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2.5 py-1.5"
              />
            </div>
          </div>
          <div className="grid grid-cols-2 gap-2">
            <div>
              <label className="block font-semibold mb-1">Email</label>
              <input
                type="email"
                value={form.email}
                onChange={(e) => setForm((f) => ({ ...f, email: e.target.value }))}
                className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2.5 py-1.5"
              />
            </div>
            <div>
              <label className="block font-semibold mb-1">Dirección Fiscal</label>
              <input
                value={form.address}
                onChange={(e) => setForm((f) => ({ ...f, address: e.target.value }))}
                className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2.5 py-1.5"
              />
            </div>
          </div>
          {editing && (
            <label className="inline-flex items-center gap-2 font-semibold cursor-pointer">
              <input
                type="checkbox"
                checked={form.isActive}
                onChange={(e) => setForm((f) => ({ ...f, isActive: e.target.checked }))}
              />
              Proveedor activo
            </label>
          )}
          <div className="flex justify-end gap-2 pt-2">
            <button
              type="button"
              onClick={() => setModalOpen(false)}
              className="rounded-lg border border-slate-300 px-3 py-1.5 font-semibold"
            >
              Cancelar
            </button>
            <button
              type="submit"
              disabled={saving}
              className="rounded-lg bg-brand-600 px-4 py-1.5 font-bold text-white hover:bg-brand-700 disabled:opacity-50"
            >
              {saving ? 'Guardando...' : 'Guardar Proveedor'}
            </button>
          </div>
        </form>
      </Modal>
    </div>
  );
}
