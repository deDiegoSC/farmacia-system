import React, { useCallback, useEffect, useState } from 'react';
import { MonitorCheck, Plus, ReceiptText } from 'lucide-react';
import { useAppShared } from '../../../core/context/AppSharedContext';
import { parseJsonSafe } from '../../../core/utils/uuid';

export default function RegistersSeriesAdminPanel() {
  const { currentUser, notify, broadcastDataChange } = useAppShared();
  const branchId = currentUser?.branchId ?? 1;

  const [registers, setRegisters] = useState<any[]>([]);
  const [seriesList, setSeriesList] = useState<any[]>([]);

  const [newRegCode, setNewRegCode] = useState('');
  const [newRegName, setNewRegName] = useState('');

  const [newSeriesDocType, setNewSeriesDocType] = useState('BOLETA');
  const [newSeriesCode, setNewSeriesCode] = useState('');
  const [newSeriesRegId, setNewSeriesRegId] = useState<number>(1);
  const [newSeriesStartNum, setNewSeriesStartNum] = useState('0');

  const loadAll = useCallback(async () => {
    try {
      const [regRes, serRes] = await Promise.all([
        fetch('/api/v1/admin/cash-registers'),
        fetch('/api/v1/admin/document-series'),
      ]);
      if (regRes.ok) {
        const regs = await regRes.json();
        setRegisters(regs);
        if (regs.length > 0 && !regs.some((r: any) => r.id === newSeriesRegId)) {
          setNewSeriesRegId(regs[0].id);
        }
      }
      if (serRes.ok) setSeriesList(await serRes.json());
    } catch {
      notify('err', 'Error al cargar cajas y series.');
    }
  }, [newSeriesRegId, notify]);

  useEffect(() => {
    loadAll();
  }, [loadAll]);

  const handleCreateRegister = async (e: React.FormEvent) => {
    e.preventDefault();
    try {
      const res = await fetch('/api/v1/admin/cash-registers', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ branchId, code: newRegCode, name: newRegName }),
      });
      const data = await parseJsonSafe(res);
      if (!res.ok) {
        notify('err', data.message || 'No se pudo crear la caja.');
        return;
      }
      setNewRegCode('');
      setNewRegName('');
      broadcastDataChange();
      notify('ok', 'Caja registradora creada.');
      loadAll();
    } catch {
      notify('err', 'Error al crear caja.');
    }
  };

  const handleToggleRegister = async (reg: any) => {
    try {
      const res = await fetch(`/api/v1/admin/cash-registers/${reg.id}`, {
        method: 'PUT',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ name: reg.name, isActive: !reg.is_active }),
      });
      if (res.ok) {
        broadcastDataChange();
        loadAll();
      }
    } catch {
      notify('err', 'No se pudo actualizar estado de caja.');
    }
  };

  const handleCreateSeries = async (e: React.FormEvent) => {
    e.preventDefault();
    try {
      const res = await fetch('/api/v1/admin/document-series', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          branchId,
          cashRegisterId: newSeriesRegId || null,
          docType: newSeriesDocType,
          series: newSeriesCode,
          currentNumber: Number(newSeriesStartNum || 0),
        }),
      });
      const data = await parseJsonSafe(res);
      if (!res.ok) {
        notify('err', data.message || 'No se pudo crear la serie.');
        return;
      }
      setNewSeriesCode('');
      setNewSeriesStartNum('0');
      notify('ok', 'Serie de comprobantes creada.');
      loadAll();
    } catch {
      notify('err', 'Error al crear serie.');
    }
  };

  const handleToggleSeries = async (ser: any) => {
    try {
      const res = await fetch(`/api/v1/admin/document-series/${ser.id}`, {
        method: 'PUT',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          cashRegisterId: ser.cash_register_id,
          currentNumber: ser.current_number,
          isActive: !ser.is_active,
        }),
      });
      if (res.ok) loadAll();
    } catch {
      notify('err', 'No se pudo actualizar serie.');
    }
  };

  return (
    <div className="grid grid-cols-1 lg:grid-cols-12 gap-4 text-xs">
      <section className="lg:col-span-5 rounded-xl border border-[var(--surface-border)] bg-white dark:bg-slate-900 p-4 space-y-3">
        <h3 className="text-sm font-extrabold text-slate-900 dark:text-white flex items-center gap-1.5">
          <MonitorCheck className="w-4 h-4 text-brand-600" /> Cajas Registradoras
        </h3>
        <form onSubmit={handleCreateRegister} className="flex gap-2">
          <input
            value={newRegCode}
            onChange={(e) => setNewRegCode(e.target.value)}
            required
            maxLength={10}
            placeholder="CAJA-02"
            className="w-24 rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-800 px-2 py-1.5 font-mono uppercase"
          />
          <input
            value={newRegName}
            onChange={(e) => setNewRegName(e.target.value)}
            required
            placeholder="Nombre / Ubicación"
            className="flex-1 rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-800 px-2 py-1.5"
          />
          <button
            type="submit"
            className="rounded-lg bg-brand-600 hover:bg-brand-700 text-white font-bold px-3 py-1.5 inline-flex items-center gap-1"
          >
            <Plus className="w-3.5 h-3.5" aria-hidden="true" /> Crear
          </button>
        </form>

        <table className="w-full text-left border-collapse">
          <thead className="bg-slate-50 dark:bg-slate-800 text-slate-500">
            <tr>
              <th className="py-1.5 px-2">Código</th>
              <th className="py-1.5 px-2">Nombre</th>
              <th className="py-1.5 px-2 text-right">Estado</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-200 dark:divide-slate-800">
            {registers.map((r) => (
              <tr key={r.id}>
                <td className="py-1.5 px-2 font-mono font-bold">{r.code}</td>
                <td className="py-1.5 px-2">{r.name}</td>
                <td className="py-1.5 px-2 text-right">
                  <button
                    type="button"
                    onClick={() => handleToggleRegister(r)}
                    className={`px-2 py-0.5 rounded-full text-[10px] font-bold border ${
                      r.is_active
                        ? 'bg-emerald-50 text-emerald-800 border-emerald-300 dark:bg-emerald-950/70 dark:text-emerald-200 dark:border-emerald-700'
                        : 'bg-slate-100 text-slate-700 border-slate-300 dark:bg-slate-800 dark:text-slate-300 dark:border-slate-600'
                    }`}
                  >
                    {r.is_active ? 'ACTIVA' : 'INACTIVA'}
                  </button>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </section>

      <section className="lg:col-span-7 rounded-xl border border-[var(--surface-border)] bg-white dark:bg-slate-900 p-4 space-y-3">
        <h3 className="text-sm font-extrabold text-slate-900 dark:text-white flex items-center gap-1.5">
          <ReceiptText className="w-4 h-4 text-brand-600" /> Series y Correlativos SUNAT
        </h3>
        <form onSubmit={handleCreateSeries} className="grid grid-cols-2 sm:grid-cols-5 gap-2">
          <select
            value={newSeriesDocType}
            onChange={(e) => setNewSeriesDocType(e.target.value)}
            className="rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-800 px-2 py-1.5"
          >
            <option value="BOLETA">BOLETA</option>
            <option value="FACTURA">FACTURA</option>
            <option value="NOTA_CREDITO">NOTA_CREDITO</option>
            <option value="NOTA_VENTA">NOTA_VENTA</option>
          </select>
          <input
            value={newSeriesCode}
            onChange={(e) => setNewSeriesCode(e.target.value)}
            required
            maxLength={4}
            placeholder="Ej. B002"
            className="rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-800 px-2 py-1.5 font-mono uppercase"
          />
          <select
            value={newSeriesRegId}
            onChange={(e) => setNewSeriesRegId(Number(e.target.value))}
            className="rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-800 px-2 py-1.5"
          >
            {registers.map((r) => (
              <option key={r.id} value={r.id}>
                {r.code}
              </option>
            ))}
          </select>
          <input
            type="number"
            min={0}
            value={newSeriesStartNum}
            onChange={(e) => setNewSeriesStartNum(e.target.value)}
            placeholder="N° Inicial"
            className="rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-800 px-2 py-1.5 text-right"
          />
          <button
            type="submit"
            className="rounded-lg bg-brand-600 hover:bg-brand-700 text-white font-bold px-3 py-1.5 inline-flex items-center justify-center gap-1"
          >
            <Plus className="w-3.5 h-3.5" aria-hidden="true" /> Serie
          </button>
        </form>

        <table className="w-full text-left border-collapse">
          <thead className="bg-slate-50 dark:bg-slate-800 text-slate-500">
            <tr>
              <th className="py-1.5 px-2">Tipo</th>
              <th className="py-1.5 px-2">Serie</th>
              <th className="py-1.5 px-2">Caja Asignada</th>
              <th className="py-1.5 px-2 text-right">Correlativo</th>
              <th className="py-1.5 px-2 text-right">Estado</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-200 dark:divide-slate-800">
            {seriesList.map((s) => (
              <tr key={s.id}>
                <td className="py-1.5 px-2 font-semibold">{s.doc_type}</td>
                <td className="py-1.5 px-2 font-mono font-bold">{s.series}</td>
                <td className="py-1.5 px-2">{s.cash_register_code || 'Todas'}</td>
                <td className="py-1.5 px-2 text-right font-mono tabular-nums">{s.current_number}</td>
                <td className="py-1.5 px-2 text-right">
                  <button
                    type="button"
                    onClick={() => handleToggleSeries(s)}
                    className={`px-2 py-0.5 rounded-full text-[10px] font-bold border ${
                      s.is_active
                        ? 'bg-emerald-50 text-emerald-800 border-emerald-300 dark:bg-emerald-950/70 dark:text-emerald-200 dark:border-emerald-700'
                        : 'bg-slate-100 text-slate-700 border-slate-300 dark:bg-slate-800 dark:text-slate-300 dark:border-slate-600'
                    }`}
                  >
                    {s.is_active ? 'ACTIVA' : 'INACTIVA'}
                  </button>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </section>
    </div>
  );
}
