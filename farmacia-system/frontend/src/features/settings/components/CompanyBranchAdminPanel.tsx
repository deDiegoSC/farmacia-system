import React, { useCallback, useEffect, useState } from 'react';
import { Building2, Loader2, Save, Search } from 'lucide-react';
import { useAppShared } from '../../../core/context/AppSharedContext';
import { lookupRuc } from '../../../core/utils/documentLookup';
import { parseJsonSafe } from '../../../core/utils/uuid';

export default function CompanyBranchAdminPanel() {
  const { notify, broadcastDataChange } = useAppShared();
  const [loading, setLoading] = useState(true);
  const [saving, setSaving] = useState(false);
  const [lookingUpRuc, setLookingUpRuc] = useState(false);
  const [form, setForm] = useState({
    code: '001',
    name: '',
    ruc: '',
    address: '',
    ubigeo: '',
    phone: '',
    sunatEstablishmentCode: '0000',
  });

  const loadBranch = useCallback(async () => {
    setLoading(true);
    try {
      const res = await fetch('/api/v1/admin/branch');
      const data = await parseJsonSafe(res);
      if (!res.ok) {
        notify('err', data?.message || 'No se pudieron cargar los datos de la empresa.');
        return;
      }
      setForm({
        code: String(data.code || '001'),
        name: String(data.name || ''),
        ruc: String(data.ruc || ''),
        address: String(data.address || ''),
        ubigeo: String(data.ubigeo || ''),
        phone: String(data.phone || ''),
        sunatEstablishmentCode: String(data.sunat_establishment_code || '0000'),
      });
    } catch {
      notify('err', 'Error de conexión al cargar datos de la empresa.');
    } finally {
      setLoading(false);
    }
  }, [notify]);

  useEffect(() => {
    loadBranch();
  }, [loadBranch]);

  const handleLookupRuc = async () => {
    const clean = form.ruc.trim();
    if (!/^\d{11}$/.test(clean)) {
      notify('err', 'Ingrese un RUC válido de 11 dígitos para consultar en SUNAT.');
      return;
    }
    setLookingUpRuc(true);
    try {
      const data = await lookupRuc(clean);
      setForm((f) => ({
        ...f,
        name: data.businessName || f.name,
        address: data.address || f.address,
      }));
      const cond = [data.status, data.condition].filter(Boolean).join(' / ');
      notify('ok', `SUNAT: ${data.businessName}${cond ? ` (${cond})` : ''}`);
    } catch (err: any) {
      notify('err', err?.message || 'No se pudo consultar el RUC en SUNAT.');
    } finally {
      setLookingUpRuc(false);
    }
  };

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!/^\d{11}$/.test(form.ruc.trim())) {
      notify('err', 'El RUC de la empresa debe tener exactamente 11 dígitos.');
      return;
    }
    if (!form.name.trim()) {
      notify('err', 'El nombre o razón social de la empresa es obligatorio.');
      return;
    }
    setSaving(true);
    try {
      const res = await fetch('/api/v1/admin/branch', {
        method: 'PUT',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          name: form.name.trim(),
          ruc: form.ruc.trim(),
          address: form.address.trim(),
          ubigeo: form.ubigeo.trim(),
          phone: form.phone.trim(),
          sunatEstablishmentCode: form.sunatEstablishmentCode.trim() || '0000',
        }),
      });
      const data = await parseJsonSafe(res);
      if (!res.ok) {
        notify('err', data?.message || 'No se pudieron guardar los datos de la empresa.');
        return;
      }
      notify('ok', 'Datos de la empresa actualizados. Los tickets y comprobantes ya mostrarán esta información.');
      await loadBranch();
      broadcastDataChange();
    } catch {
      notify('err', 'Error de conexión al guardar los datos de la empresa.');
    } finally {
      setSaving(false);
    }
  };

  return (
    <div className="grid grid-cols-1 lg:grid-cols-12 gap-4 text-xs">
      <form
        onSubmit={handleSubmit}
        className="lg:col-span-7 rounded-xl border border-[var(--surface-border)] bg-white dark:bg-slate-900 p-4 space-y-3"
      >
        <div className="flex items-center justify-between border-b border-slate-200 dark:border-slate-800 pb-2">
          <div>
            <h3 className="text-sm font-extrabold text-slate-900 dark:text-white flex items-center gap-1.5">
              <Building2 className="w-4 h-4 text-brand-600" />
              Datos de la Empresa y Sede ({form.code})
            </h3>
            <p className="text-[11px] text-slate-500 dark:text-slate-400">
              Esta información aparece en la cabecera de los tickets 80 mm, boletas, facturas y archivos XML SUNAT.
            </p>
          </div>
        </div>

        {loading ? (
          <div className="py-8 text-center text-slate-500">Cargando datos de la empresa...</div>
        ) : (
          <>
            <div className="grid grid-cols-1 sm:grid-cols-3 gap-2.5">
              <div>
                <label htmlFor="company-ruc" className="block font-semibold mb-1">
                  RUC (11 dígitos) *
                </label>
                <div className="flex gap-1">
                  <input
                    id="company-ruc"
                    required
                    maxLength={11}
                    value={form.ruc}
                    onChange={(e) => setForm((f) => ({ ...f, ruc: e.target.value.replace(/\D/g, '') }))}
                    placeholder="20600000001"
                    className="w-full min-w-0 rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2.5 py-1.5 font-mono"
                  />
                  <button
                    type="button"
                    onClick={handleLookupRuc}
                    disabled={lookingUpRuc || form.ruc.trim().length !== 11}
                    title="Consultar razón social y dirección en SUNAT"
                    aria-label="Consultar RUC en SUNAT"
                    className="shrink-0 inline-flex items-center justify-center rounded-lg border border-brand-300 bg-brand-50 hover:bg-brand-100 text-brand-800 dark:bg-brand-950/60 dark:border-brand-700 dark:text-brand-200 px-2.5 py-1.5 font-bold disabled:opacity-40"
                  >
                    {lookingUpRuc ? <Loader2 className="w-3.5 h-3.5 animate-spin" /> : <Search className="w-3.5 h-3.5" />}
                  </button>
                </div>
              </div>

              <div className="sm:col-span-2">
                <label htmlFor="company-name" className="block font-semibold mb-1">
                  Razón Social / Nombre Comercial en Tickets *
                </label>
                <input
                  id="company-name"
                  required
                  value={form.name}
                  onChange={(e) => setForm((f) => ({ ...f, name: e.target.value }))}
                  placeholder="BOTICA SALUD INTEGRAL S.A.C."
                  className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2.5 py-1.5"
                />
              </div>
            </div>

            <div>
              <label htmlFor="company-address" className="block font-semibold mb-1">
                Dirección Fiscal
              </label>
              <input
                id="company-address"
                value={form.address}
                onChange={(e) => setForm((f) => ({ ...f, address: e.target.value }))}
                placeholder="AV. PRINCIPAL 123 - LIMA"
                className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2.5 py-1.5"
              />
            </div>

            <div className="grid grid-cols-1 sm:grid-cols-3 gap-2.5">
              <div>
                <label htmlFor="company-phone" className="block font-semibold mb-1">
                  Teléfono
                </label>
                <input
                  id="company-phone"
                  value={form.phone}
                  onChange={(e) => setForm((f) => ({ ...f, phone: e.target.value }))}
                  placeholder="01-5551234"
                  className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2.5 py-1.5"
                />
              </div>
              <div>
                <label htmlFor="company-ubigeo" className="block font-semibold mb-1">
                  Ubigeo (6 dígitos)
                </label>
                <input
                  id="company-ubigeo"
                  maxLength={6}
                  value={form.ubigeo}
                  onChange={(e) => setForm((f) => ({ ...f, ubigeo: e.target.value.replace(/\D/g, '') }))}
                  placeholder="150101"
                  className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2.5 py-1.5 font-mono"
                />
              </div>
              <div>
                <label htmlFor="company-est-code" className="block font-semibold mb-1">
                  Cód. Anexo SUNAT (4 dígitos)
                </label>
                <input
                  id="company-est-code"
                  maxLength={4}
                  value={form.sunatEstablishmentCode}
                  onChange={(e) =>
                    setForm((f) => ({ ...f, sunatEstablishmentCode: e.target.value.replace(/\D/g, '') }))
                  }
                  placeholder="0000"
                  className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2.5 py-1.5 font-mono"
                />
              </div>
            </div>

            <div className="flex justify-end pt-2 border-t border-slate-200 dark:border-slate-800">
              <button
                type="submit"
                disabled={saving}
                className="inline-flex items-center gap-1.5 rounded-lg bg-brand-600 hover:bg-brand-700 text-white font-bold px-4 py-2 disabled:opacity-50"
              >
                <Save className="w-3.5 h-3.5" aria-hidden="true" />
                {saving ? 'Guardando...' : 'Guardar Datos de la Empresa'}
              </button>
            </div>
          </>
        )}
      </form>

      {/* Vista previa de cabecera en Ticket 80mm */}
      <div className="lg:col-span-5 rounded-xl border border-[var(--surface-border)] bg-white dark:bg-slate-900 p-4 space-y-3">
        <div className="text-xs font-extrabold uppercase tracking-wide text-slate-700 dark:text-slate-200">
          Vista Previa en Ticket Térmico 80 mm
        </div>
        <div className="rounded-lg bg-slate-100 dark:bg-slate-950 p-4 border border-slate-200 dark:border-slate-800">
          <div className="w-[260px] mx-auto bg-white text-slate-950 font-mono text-[11px] leading-snug p-4 border border-dashed border-slate-300 shadow-sm text-center">
            <div className="font-bold text-xs uppercase tracking-tight">
              {form.name.trim() || 'NOMBRE DE TU BOTICA'}
            </div>
            <div className="font-semibold">RUC: {form.ruc.trim() || '00000000000'}</div>
            <div className="text-[10px] text-slate-700">
              {form.address.trim() || 'DIRECCIÓN FISCAL POR CONFIGURAR'}
            </div>
            {form.phone.trim() && (
              <div className="text-[10px] text-slate-700">Tel: {form.phone.trim()}</div>
            )}
            <div className="border-t border-dashed border-slate-400 mt-2 pt-2 text-[10px] font-bold">
              BOLETA DE VENTA ELECTRÓNICA
            </div>
          </div>
        </div>
      </div>
    </div>
  );
}
