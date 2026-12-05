import React, { useCallback, useEffect, useState } from 'react';
import { Banknote, Loader2, Lock, Plus, Search, Unlock } from 'lucide-react';
import { formatDatePE, formatPEN, Modal } from '../../components/ui/DesignSystem';
import { useAppShared } from '../../core/context/AppSharedContext';
import { MdiModuleProps } from '../../core/mdi/types';
import { useMdiWindow } from '../../core/mdi/WindowManagerContext';
import { lookupDni, lookupRuc } from '../../core/utils/documentLookup';
import { parseJsonSafe } from '../../core/utils/uuid';

export default function CustomersModule({ windowId }: MdiModuleProps) {
  const {
    customers,
    activeOperator,
    currentUser,
    hasPermission,
    logout,
    dataVersion,
    broadcastDataChange,
    notify,
  } = useAppShared();
  const { setDirty, setMeta } = useMdiWindow(windowId);

  const [newCustDocType, setNewCustDocType] = useState<string>('1');
  const [newCustDocNum, setNewCustDocNum] = useState<string>('');
  const [newCustName, setNewCustName] = useState<string>('');
  const [newCustCredit, setNewCustCredit] = useState<string>('0');
  const [lookingUpCustDoc, setLookingUpCustDoc] = useState<boolean>(false);

  const handleLookupCustomerDoc = async () => {
    const clean = newCustDocNum.trim();
    setLookingUpCustDoc(true);
    try {
      if (newCustDocType === '1' && /^\d{8}$/.test(clean)) {
        const res = await lookupDni(clean);
        if (res.fullName) setNewCustName(res.fullName);
        notify('ok', `RENIEC: ${res.fullName}`);
      } else if (newCustDocType === '6' && /^\d{11}$/.test(clean)) {
        const res = await lookupRuc(clean);
        if (res.businessName) setNewCustName(res.businessName);
        notify('ok', `SUNAT: ${res.businessName}`);
      } else {
        notify('err', 'Use DNI de 8 dígitos o RUC de 11 dígitos para consultar.');
      }
    } catch (err: any) {
      notify('err', err?.message || 'No se pudo consultar el documento.');
    } finally {
      setLookingUpCustDoc(false);
    }
  };

  const [cashSessionInfo, setCashSessionInfo] = useState<any>({
    hasOpenSession: false,
    session: {},
    todayPayments: [],
    expectedCash: 0,
    recentSessions: [],
    cashRegisters: [],
  });
  const [usersList, setUsersList] = useState<any[]>([]);
  const [countedCashArqueo, setCountedCashArqueo] = useState<string>('');

  // Apertura de turno nuevo
  const [openRegisterId, setOpenRegisterId] = useState<number>(1);
  const [openUserId, setOpenUserId] = useState<number>(1);
  const [openingBalanceInput, setOpeningBalanceInput] = useState<string>('100.00');

  // Modal cierre de turno
  const [closeModalOpen, setCloseModalOpen] = useState<boolean>(false);
  const [closePin, setClosePin] = useState<string>('');

  // Cuentas por Cobrar (CxC)
  const [receivables, setReceivables] = useState<any[]>([]);
  const [receivableFilter, setReceivableFilter] = useState<string>('OPEN');
  const [collectTarget, setCollectTarget] = useState<any | null>(null);
  const [collectAmount, setCollectAmount] = useState<string>('');
  const [collectMethod, setCollectMethod] = useState<string>('CASH');
  const [collecting, setCollecting] = useState<boolean>(false);

  const canAdminUsers = hasPermission('USERS_ADMIN');
  const canCollectReceivables = hasPermission('POS_SELL') || hasPermission('CASH_SESSION_MANAGE');

  const loadSessionAndUsers = useCallback(async () => {
    try {
      const [csRes, recRes] = await Promise.all([
        fetch('/api/cash-sessions/active'),
        fetch(`/api/receivables${receivableFilter ? `?status=${receivableFilter}` : ''}`),
      ]);
      if (csRes.ok) {
        const data = await csRes.json();
        setCashSessionInfo(data);
        if (data.cashRegisters?.length > 0) {
          setOpenRegisterId((prev) => prev || data.cashRegisters[0].id);
        }
      }
      if (recRes.ok) {
        setReceivables(await recRes.json());
      }
      if (canAdminUsers) {
        const uRes = await fetch('/api/users');
        if (uRes.ok) setUsersList(await uRes.json());
      } else {
        setUsersList([]);
      }
    } catch {
      // ignore
    }
  }, [canAdminUsers, receivableFilter]);

  const handleConfirmCollect = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!collectTarget) return;
    const numeric = Number(collectAmount);
    if (!Number.isFinite(numeric) || numeric <= 0) {
      notify('err', 'Ingrese un monto de abono válido mayor a 0');
      return;
    }
    setCollecting(true);
    try {
      const res = await fetch(`/api/receivables/${collectTarget.id}/payments`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ amount: numeric, paymentMethod: collectMethod }),
      });
      const data = await parseJsonSafe(res);
      if (!res.ok) {
        notify('err', data.message || 'No se pudo registrar el cobro CxC');
        return;
      }
      notify('ok', `Abono aplicado (${collectMethod}). Saldo restante: ${formatPEN(data.newBalance ?? 0)}`);
      setCollectTarget(null);
      broadcastDataChange();
      loadSessionAndUsers();
    } catch {
      notify('err', 'Error de conexión al registrar cobro CxC');
    } finally {
      setCollecting(false);
    }
  };

  useEffect(() => {
    loadSessionAndUsers();
  }, [loadSessionAndUsers, dataVersion]);

  useEffect(() => {
    const dirtyCustomer = newCustDocNum.trim() !== '' || newCustName.trim() !== '';
    const dirtyArqueo = countedCashArqueo.trim() !== '';
    setDirty(
      dirtyCustomer || dirtyArqueo,
      dirtyCustomer
        ? 'Tiene un registro de cliente nuevo sin guardar.'
        : 'Tiene un conteo de arqueo de caja ingresado sin cerrar turno.',
    );
    setMeta({
      subtitle: `${cashSessionInfo.hasOpenSession ? 'Caja ABIERTA' : 'Caja CERRADA'} · ${
        activeOperator.split(' ')[0]
      }`,
    });
  }, [
    newCustDocNum,
    newCustName,
    countedCashArqueo,
    activeOperator,
    cashSessionInfo.hasOpenSession,
    setDirty,
    setMeta,
  ]);

  const handleCreateCustomer = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!newCustDocNum.trim() || !newCustName.trim()) {
      notify('err', 'Complete el número de documento y nombre del cliente.');
      return;
    }
    const res = await fetch('/api/customers', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        docType: newCustDocType,
        docNumber: newCustDocNum.trim(),
        fullName: newCustName.trim().toUpperCase(),
        creditLimit: Number(newCustCredit) || 0,
      }),
    });
    if (res.ok) {
      notify('ok', `Cliente ${newCustName.toUpperCase()} guardado correctamente.`);
      setNewCustDocNum('');
      setNewCustName('');
      setNewCustCredit('0');
      broadcastDataChange();
    }
  };

  const handleOpenCashSession = async (e: React.FormEvent) => {
    e.preventDefault();
    const res = await fetch('/api/cash-sessions/open', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        cashRegisterId: openRegisterId,
        userId: openUserId,
        openingBalance: Number(openingBalanceInput) || 0,
      }),
    });
    const data = await res.json();
    if (res.ok) {
      notify('ok', `Turno de caja #${data.id} abierto con fondo inicial ${formatPEN(data.openingBalance)}.`);
      broadcastDataChange();
    } else {
      notify('err', data.message || 'No se pudo abrir el turno de caja');
    }
  };

  const expectedCashInDrawer = Number(cashSessionInfo.expectedCash ?? 0);
  const countedNum = countedCashArqueo !== '' ? Number(countedCashArqueo) : expectedCashInDrawer;
  const diffArqueo = countedCashArqueo !== '' ? countedNum - expectedCashInDrawer : 0;

  const handleConfirmCloseCashSession = async (e: React.FormEvent) => {
    e.preventDefault();
    const sid = cashSessionInfo.session?.id;
    if (!sid) return;
    const res = await fetch(`/api/cash-sessions/${sid}/close`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        countedCash: countedNum,
        userId: cashSessionInfo.session?.user_id || 1,
        supervisorPin: closePin.trim(),
      }),
    });
    const data = await res.json();
    if (res.ok) {
      notify(
        'ok',
        `Turno #${data.id} cerrado. Esperado: ${formatPEN(data.expectedCash)} | Contado: ${formatPEN(data.countedCash)} | Dif: ${formatPEN(data.difference)}.`,
      );
      setCloseModalOpen(false);
      setClosePin('');
      setCountedCashArqueo('');
      broadcastDataChange();
    } else {
      notify('err', data.message || 'No se pudo cerrar el turno de caja');
    }
  };

  return (
    <div className="h-full overflow-y-auto p-3">
      <div className="grid grid-cols-1 lg:grid-cols-12 gap-4 text-xs">
        {/* Columna Izquierda: Clientes */}
        <div className="lg:col-span-6 space-y-3">
          <form
            onSubmit={handleCreateCustomer}
            className="bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl p-4 shadow-sm space-y-2.5"
          >
            <h3 className="text-sm font-bold text-slate-900 dark:text-white border-b border-slate-200 dark:border-slate-700 pb-2">
              Alta Rápida de Cliente / Empresa (DNI / RUC)
            </h3>
            <div className="grid grid-cols-12 gap-2">
              <div className="col-span-3">
                <label className="text-slate-600 dark:text-slate-400 font-semibold block mb-1">Tipo</label>
                <select
                  value={newCustDocType}
                  onChange={(e) => setNewCustDocType(e.target.value)}
                  className="w-full bg-slate-50 dark:bg-slate-900 border border-slate-300 dark:border-slate-700 rounded-lg px-2 py-1.5 font-bold"
                >
                  <option value="1">DNI (1)</option>
                  <option value="6">RUC (6)</option>
                  <option value="4">C.E. (4)</option>
                </select>
              </div>
              <div className="col-span-4">
                <label className="text-slate-600 dark:text-slate-400 font-semibold block mb-1">
                  N° Documento
                </label>
                <div className="flex gap-1">
                  <input
                    type="text"
                    required
                    value={newCustDocNum}
                    onChange={(e) => setNewCustDocNum(e.target.value)}
                    placeholder="8 o 11 dígitos"
                    className="w-full min-w-0 bg-slate-50 dark:bg-slate-900 border border-slate-300 dark:border-slate-700 rounded-lg px-2.5 py-1.5 font-mono"
                  />
                  {(newCustDocType === '1' || newCustDocType === '6') && (
                    <button
                      type="button"
                      onClick={handleLookupCustomerDoc}
                      disabled={
                        lookingUpCustDoc ||
                        (newCustDocType === '1' && newCustDocNum.trim().length !== 8) ||
                        (newCustDocType === '6' && newCustDocNum.trim().length !== 11)
                      }
                      title={newCustDocType === '1' ? 'Consultar DNI en RENIEC' : 'Consultar RUC en SUNAT'}
                      className="shrink-0 inline-flex items-center px-2 py-1.5 rounded-lg border border-brand-300 bg-brand-50 hover:bg-brand-100 text-brand-800 dark:bg-brand-950/60 dark:border-brand-700 dark:text-brand-200 font-bold disabled:opacity-40"
                    >
                      {lookingUpCustDoc ? (
                        <Loader2 className="w-3.5 h-3.5 animate-spin" />
                      ) : (
                        <Search className="w-3.5 h-3.5" />
                      )}
                    </button>
                  )}
                </div>
              </div>
              <div className="col-span-5">
                <label className="text-slate-600 dark:text-slate-400 font-semibold block mb-1">
                  Límite Crédito (S/)
                </label>
                <input
                  type="number"
                  step="10"
                  value={newCustCredit}
                  onChange={(e) => setNewCustCredit(e.target.value)}
                  className="w-full bg-slate-50 dark:bg-slate-900 border border-slate-300 dark:border-slate-700 rounded-lg px-2.5 py-1.5 text-right font-bold tabular-nums"
                />
              </div>
            </div>
            <div className="flex gap-2">
              <input
                type="text"
                required
                value={newCustName}
                onChange={(e) => setNewCustName(e.target.value)}
                placeholder="Nombres y Apellidos o Razón Social completa..."
                className="flex-1 bg-slate-50 dark:bg-slate-900 border border-slate-300 dark:border-slate-700 rounded-lg px-3 py-1.5 uppercase"
              />
              <button
                type="submit"
                className="px-4 py-1.5 rounded-lg bg-brand-600 hover:bg-brand-700 text-white font-bold flex items-center gap-1"
              >
                <Plus className="w-3.5 h-3.5" /> Guardar Cliente
              </button>
            </div>
          </form>

          <div className="bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl p-4 shadow-sm">
            <h3 className="text-sm font-bold text-slate-900 dark:text-white mb-3">
              Padrón de Clientes y Cuentas por Cobrar
            </h3>
            <table className="w-full text-left border-collapse">
              <thead>
                <tr className="border-b border-slate-200 dark:border-slate-700 text-slate-500 dark:text-slate-400">
                  <th className="py-2 px-2">Documento</th>
                  <th className="py-2 px-2">Nombre / Razón Social</th>
                  <th className="py-2 px-2 text-right">Límite Crédito</th>
                  <th className="py-2 px-2 text-right">Deuda Actual</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-200 dark:divide-slate-700">
                {customers.map((c) => (
                  <tr key={c.id}>
                    <td className="py-2 px-2 font-mono">{c.doc_number}</td>
                    <td className="py-2 px-2 font-bold text-slate-900 dark:text-white">{c.full_name}</td>
                    <td className="py-2 px-2 text-right tabular-nums">{formatPEN(c.credit_limit)}</td>
                    <td className="py-2 px-2 text-right font-bold text-amber-700 dark:text-amber-400 tabular-nums">
                      {formatPEN(c.current_debt)}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>

          <div className="mt-4 bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl p-4 shadow-sm space-y-2.5">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <h3 className="text-sm font-bold text-slate-900 dark:text-white">
                Cuentas por Cobrar (CxC — Ventas al Crédito)
              </h3>
              <select
                value={receivableFilter}
                onChange={(e) => setReceivableFilter(e.target.value)}
                className="rounded-lg border border-slate-300 dark:border-slate-600 bg-slate-50 dark:bg-slate-900 px-2 py-1 text-xs font-semibold"
              >
                <option value="OPEN">Pendientes (OPEN)</option>
                <option value="PAID">Cobradas (PAID)</option>
                <option value="">Todas</option>
              </select>
            </div>
            <div className="max-h-64 overflow-y-auto">
              <table className="w-full text-xs">
                <thead className="sticky top-0 z-10 bg-slate-50 dark:bg-slate-900 text-slate-500">
                  <tr>
                    <th className="py-1.5 px-2 text-left">Cliente / Doc</th>
                    <th className="py-1.5 px-2 text-left">Comprobante</th>
                    <th className="py-1.5 px-2 text-right">Saldo</th>
                    <th className="py-1.5 px-2 text-right">Acción</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-200 dark:divide-slate-700">
                  {receivables.map((rec) => (
                    <tr key={rec.id}>
                      <td className="py-1.5 px-2">
                        <div className="font-bold text-slate-900 dark:text-white">{rec.customer_name}</div>
                        <div className="text-[10px] text-slate-500">Vence: {formatDatePE(rec.due_date)}</div>
                      </td>
                      <td className="py-1.5 px-2 font-mono">{rec.document_number}</td>
                      <td className="py-1.5 px-2 text-right font-extrabold text-amber-700 dark:text-amber-400 tabular-nums">
                        {formatPEN(rec.balance)}
                      </td>
                      <td className="py-1.5 px-2 text-right">
                        {canCollectReceivables && rec.status === 'OPEN' && Number(rec.balance) > 0 ? (
                          <button
                            type="button"
                            onClick={() => {
                              setCollectTarget(rec);
                              setCollectAmount(String(rec.balance));
                              setCollectMethod('CASH');
                            }}
                            className="inline-flex items-center gap-1 rounded bg-emerald-600 text-white px-2 py-1 text-[11px] font-bold hover:bg-emerald-700"
                          >
                            <Banknote className="w-3 h-3" /> Cobrar Abono
                          </button>
                        ) : (
                          <span className="text-[10px] font-bold text-slate-500">{rec.status}</span>
                        )}
                      </td>
                    </tr>
                  ))}
                  {receivables.length === 0 && (
                    <tr>
                      <td colSpan={4} className="py-4 text-center text-slate-500">
                        Sin cuentas por cobrar para el filtro seleccionado.
                      </td>
                    </tr>
                  )}
                </tbody>
              </table>
            </div>
          </div>
        </div>

        {/* Columna Derecha: Apertura / Cierre / Arqueo de Caja + Operadores */}
        <div className="lg:col-span-6 space-y-3">
          {cashSessionInfo.hasOpenSession ? (
            <div className="bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl p-4 shadow-sm space-y-3">
              <div className="flex items-center justify-between border-b border-slate-200 dark:border-slate-700 pb-2">
                <div>
                  <h3 className="text-sm font-bold text-slate-900 dark:text-white">
                    Turno Activo #{cashSessionInfo.session?.id} — {cashSessionInfo.session?.register_code}
                  </h3>
                  <p className="text-[11px] text-slate-500">
                    Cajero: <b>{cashSessionInfo.session?.cashier_name}</b> • Apertura:{' '}
                    {formatPEN(cashSessionInfo.session?.opening_balance)}
                  </p>
                </div>
                <span className="px-2.5 py-1 rounded-lg bg-emerald-50 text-emerald-800 border border-emerald-300 font-bold">
                  TURNO ABIERTO
                </span>
              </div>

              <div>
                <h4 className="font-bold text-slate-700 dark:text-slate-300 mb-1.5">
                  Cobros del Turno Actual por Medio de Pago
                </h4>
                <div className="grid grid-cols-2 sm:grid-cols-5 gap-2">
                  {(['CASH', 'YAPE', 'PLIN', 'CARD_POS', 'TRANSFER'] as const).map((method) => {
                    const found = cashSessionInfo.todayPayments?.find(
                      (p: any) => p.payment_method === method,
                    );
                    return (
                      <div
                        key={method}
                        className="p-2.5 rounded-lg bg-slate-50 dark:bg-slate-900 border border-slate-200 dark:border-slate-700"
                      >
                        <div className="text-[11px] font-bold text-slate-500">{method}</div>
                        <div className="text-sm font-extrabold text-slate-900 dark:text-white tabular-nums mt-0.5">
                          {formatPEN(found?.total_amount ?? 0)}
                        </div>
                        <div className="text-[10px] text-slate-400">{found?.tx_count ?? 0} operaciones</div>
                      </div>
                    );
                  })}
                </div>
              </div>

              <div className="p-3 rounded-xl bg-slate-50 dark:bg-slate-900 border border-slate-200 dark:border-slate-700 space-y-2.5">
                <div className="flex items-center justify-between">
                  <div>
                    <span className="font-semibold text-slate-700 dark:text-slate-300">
                      Efectivo Esperado en Gaveta (Sencillo + Ventas + Cobros CxC):
                    </span>
                    {Number(cashSessionInfo.receivableCashCollected ?? 0) > 0 && (
                      <div className="text-[11px] text-emerald-700 dark:text-emerald-400 font-semibold">
                        Incluye cobros CxC en efectivo: {formatPEN(cashSessionInfo.receivableCashCollected)}
                      </div>
                    )}
                  </div>
                  <span className="text-sm font-extrabold text-slate-900 dark:text-white tabular-nums">
                    {formatPEN(expectedCashInDrawer)}
                  </span>
                </div>
                <div className="grid grid-cols-2 gap-2 items-center">
                  <div>
                    <label className="text-slate-600 dark:text-slate-400 font-semibold block mb-1">
                      Efectivo Contado en Arqueo *
                    </label>
                    <input
                      type="number"
                      step="0.10"
                      value={countedCashArqueo}
                      onChange={(e) => setCountedCashArqueo(e.target.value)}
                      placeholder={expectedCashInDrawer.toFixed(2)}
                      className="w-full bg-white dark:bg-slate-800 border border-slate-300 dark:border-slate-600 rounded-lg px-2.5 py-1.5 text-right font-bold tabular-nums"
                    />
                  </div>
                  <div className="text-right">
                    <span className="text-[11px] font-bold text-slate-500 block">Diferencia de Arqueo</span>
                    <span
                      className={`text-base font-black tabular-nums ${
                        countedCashArqueo === ''
                          ? 'text-slate-400'
                          : Math.abs(diffArqueo) < 0.01
                            ? 'text-emerald-700 dark:text-emerald-400'
                            : 'text-red-700 dark:text-red-400'
                      }`}
                    >
                      {countedCashArqueo === ''
                        ? 'Ingrese conteo'
                        : Math.abs(diffArqueo) < 0.01
                          ? 'CAJA CUADRADA (S/ 0.00)'
                          : `${diffArqueo > 0 ? 'SOBRANTE +' : 'FALTANTE '}${formatPEN(diffArqueo)}`}
                    </span>
                  </div>
                </div>

                <button
                  type="button"
                  onClick={() => {
                    if (countedCashArqueo === '') {
                      setCountedCashArqueo(expectedCashInDrawer.toFixed(2));
                    }
                    setClosePin('');
                    setCloseModalOpen(true);
                  }}
                  className="w-full py-2 rounded-lg bg-red-600 hover:bg-red-700 text-white font-bold flex items-center justify-center gap-1.5 shadow-sm"
                >
                  <Lock className="w-3.5 h-3.5" />
                  Cerrar Turno de Caja y Registrar Arqueo
                </button>
              </div>
            </div>
          ) : (
            <form
              onSubmit={handleOpenCashSession}
              className="bg-white dark:bg-slate-800 border border-red-300 dark:border-red-800 rounded-xl p-4 shadow-sm space-y-3"
            >
              <div className="flex items-center justify-between border-b border-slate-200 dark:border-slate-700 pb-2">
                <div>
                  <h3 className="text-sm font-bold text-slate-900 dark:text-white flex items-center gap-1.5">
                    <Unlock className="w-4 h-4 text-brand-600" />
                    Abrir Nuevo Turno de Caja
                  </h3>
                  <p className="text-[11px] text-red-700 dark:text-red-300 font-semibold">
                    No hay turno abierto. El cobro en POS permanecerá bloqueado hasta abrir caja.
                  </p>
                </div>
                <span className="px-2.5 py-1 rounded-lg bg-red-50 text-red-800 border border-red-300 font-bold">
                  CAJA CERRADA
                </span>
              </div>

              <div className="grid grid-cols-3 gap-2">
                <div>
                  <label className="text-slate-600 dark:text-slate-400 font-semibold block mb-1">
                    Caja Física
                  </label>
                  <select
                    value={openRegisterId}
                    onChange={(e) => setOpenRegisterId(Number(e.target.value))}
                    className="w-full bg-slate-50 dark:bg-slate-900 border border-slate-300 dark:border-slate-700 rounded-lg px-2 py-1.5 font-bold"
                  >
                    {cashSessionInfo.cashRegisters?.map((cr: any) => (
                      <option key={cr.id} value={cr.id}>
                        {cr.code} — {cr.name}
                      </option>
                    ))}
                  </select>
                </div>
                <div>
                  <label className="text-slate-600 dark:text-slate-400 font-semibold block mb-1">
                    Cajero Responsable
                  </label>
                  <select
                    value={openUserId}
                    onChange={(e) => setOpenUserId(Number(e.target.value))}
                    className="w-full bg-slate-50 dark:bg-slate-900 border border-slate-300 dark:border-slate-700 rounded-lg px-2 py-1.5"
                  >
                    {usersList.map((u) => (
                      <option key={u.id} value={u.id}>
                        {u.username} — {u.full_name}
                      </option>
                    ))}
                  </select>
                </div>
                <div>
                  <label className="text-slate-600 dark:text-slate-400 font-semibold block mb-1">
                    Sencillo Inicial (S/)
                  </label>
                  <input
                    type="number"
                    step="0.10"
                    min="0"
                    required
                    value={openingBalanceInput}
                    onChange={(e) => setOpeningBalanceInput(e.target.value)}
                    className="w-full bg-slate-50 dark:bg-slate-900 border border-slate-300 dark:border-slate-700 rounded-lg px-2.5 py-1.5 text-right font-bold tabular-nums"
                  />
                </div>
              </div>

              <button
                type="submit"
                className="w-full py-2.5 rounded-lg bg-emerald-700 hover:bg-emerald-800 text-white font-bold shadow-sm"
              >
                Abrir Turno de Caja Ahora
              </button>
            </form>
          )}

          {/* Historial de Turnos Cerrados / Abiertos */}
          <div className="bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl p-4 shadow-sm overflow-x-auto">
            <h3 className="text-sm font-bold text-slate-900 dark:text-white mb-2">
              Historial de Turnos y Cierres de Caja
            </h3>
            <table className="w-full text-left border-collapse">
              <thead>
                <tr className="border-b border-slate-200 dark:border-slate-700 text-slate-500">
                  <th className="py-1.5 px-2">Turno</th>
                  <th className="py-1.5 px-2">Cajero</th>
                  <th className="py-1.5 px-2 text-right">Apertura</th>
                  <th className="py-1.5 px-2 text-right">Esperado</th>
                  <th className="py-1.5 px-2 text-right">Contado</th>
                  <th className="py-1.5 px-2 text-right">Diferencia</th>
                  <th className="py-1.5 px-2">Estado</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-200 dark:divide-slate-700">
                {cashSessionInfo.recentSessions?.map((cs: any) => (
                  <tr key={cs.id}>
                    <td className="py-1.5 px-2 font-mono font-bold">
                      #{cs.id} ({cs.register_code})
                    </td>
                    <td className="py-1.5 px-2">{cs.cashier_name}</td>
                    <td className="py-1.5 px-2 text-right tabular-nums">{formatPEN(cs.opening_balance)}</td>
                    <td className="py-1.5 px-2 text-right tabular-nums">
                      {cs.expected_cash !== null ? formatPEN(cs.expected_cash) : '—'}
                    </td>
                    <td className="py-1.5 px-2 text-right tabular-nums">
                      {cs.counted_cash !== null ? formatPEN(cs.counted_cash) : '—'}
                    </td>
                    <td
                      className={`py-1.5 px-2 text-right font-bold tabular-nums ${
                        cs.difference === null
                          ? 'text-slate-400'
                          : Number(cs.difference) === 0
                            ? 'text-emerald-700'
                            : 'text-red-700'
                      }`}
                    >
                      {cs.difference !== null ? formatPEN(cs.difference) : '—'}
                    </td>
                    <td className="py-1.5 px-2 font-bold">{cs.status}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>

          <div className="bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl p-4 shadow-sm space-y-2.5">
            <div className="flex items-center justify-between">
              <h3 className="text-sm font-bold text-slate-900 dark:text-white">
                Cambio de Operador / Turno Activo (RBAC)
              </h3>
              <span className="text-xs font-bold text-brand-700 dark:text-brand-300">
                Activo: {activeOperator}
              </span>
            </div>
            <table className="w-full text-left border-collapse">
              <thead>
                <tr className="border-b border-slate-200 dark:border-slate-700 text-slate-500">
                  <th className="py-1.5 px-2">Usuario</th>
                  <th className="py-1.5 px-2">Nombre Completo</th>
                  <th className="py-1.5 px-2">Rol Asignado</th>
                  <th className="py-1.5 px-2 text-right">Acción</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-200 dark:divide-slate-700">
                {usersList.map((u) => (
                  <tr key={u.id}>
                    <td className="py-1.5 px-2 font-mono font-bold">{u.username}</td>
                    <td className="py-1.5 px-2">{u.full_name}</td>
                    <td className="py-1.5 px-2">
                      <span className="px-2 py-0.5 rounded bg-brand-50 dark:bg-brand-900/50 text-brand-800 dark:text-brand-200 border border-brand-200 font-bold text-[10px]">
                        {u.roles}
                      </span>
                    </td>
                    <td className="py-1.5 px-2 text-right">
                      {currentUser?.username === u.username ? (
                        <span className="inline-flex items-center px-2 py-0.5 rounded bg-emerald-50 text-emerald-800 border border-emerald-200 dark:bg-emerald-950/60 dark:text-emerald-300 text-[10px] font-bold">
                          Sesión actual
                        </span>
                      ) : (
                        <button
                          type="button"
                          onClick={logout}
                          className="px-2.5 py-1 rounded bg-slate-100 hover:bg-brand-600 hover:text-white dark:bg-slate-700 text-slate-800 dark:text-slate-100 font-bold transition-colors"
                        >
                          Cambiar sesión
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

      {/* Modal Confirmacion de Cierre de Caja */}
      <Modal
        open={closeModalOpen}
        title="Confirmar Cierre Formal de Turno de Caja"
        subtitle={`Turno #${cashSessionInfo.session?.id} — ${cashSessionInfo.session?.register_code}`}
        onClose={() => setCloseModalOpen(false)}
      >
        <form onSubmit={handleConfirmCloseCashSession} className="space-y-3 text-xs">
          <div className="p-3 rounded-lg bg-slate-50 dark:bg-slate-900 border border-slate-200 dark:border-slate-700 space-y-1 tabular-nums">
            <div className="flex justify-between">
              <span>Efectivo esperado en sistema:</span>
              <b>{formatPEN(expectedCashInDrawer)}</b>
            </div>
            <div className="flex justify-between">
              <span>Efectivo contado en arqueo:</span>
              <b>{formatPEN(countedNum)}</b>
            </div>
            <div className="flex justify-between border-t border-slate-200 dark:border-slate-700 pt-1">
              <span>Diferencia:</span>
              <b className={Math.abs(diffArqueo) < 0.01 ? 'text-emerald-700' : 'text-red-700'}>
                {formatPEN(diffArqueo)}
              </b>
            </div>
          </div>

          {Math.abs(diffArqueo) >= 0.01 && (
            <div>
              <label className="text-red-700 dark:text-red-300 font-bold flex items-center gap-1 mb-1">
                <Lock className="w-3.5 h-3.5" />
                Hay diferencia de arqueo — PIN de Supervisor obligatorio *
              </label>
              <input
                type="password"
                required
                autoFocus
                value={closePin}
                onChange={(e) => setClosePin(e.target.value)}
                placeholder="PIN de supervisor"
                className="w-full bg-slate-50 dark:bg-slate-900 border border-slate-300 dark:border-slate-700 rounded-lg px-3 py-2 font-mono"
              />
            </div>
          )}

          <div className="flex justify-end gap-2 pt-2 border-t border-slate-200 dark:border-slate-700">
            <button
              type="button"
              onClick={() => setCloseModalOpen(false)}
              className="px-3 py-1.5 rounded-lg border border-slate-300 font-semibold"
            >
              Cancelar
            </button>
            <button
              type="submit"
              className="px-4 py-1.5 rounded-lg bg-red-600 hover:bg-red-700 text-white font-bold"
            >
              Confirmar Cierre de Turno
            </button>
          </div>
        </form>
      </Modal>

      <Modal
        open={!!collectTarget}
        onClose={() => setCollectTarget(null)}
        title={`Cobrar Abono CxC — ${collectTarget?.document_number || ''}`}
        maxWidth="max-w-sm"
      >
        <form onSubmit={handleConfirmCollect} className="space-y-3 text-xs">
          <p className="text-slate-500">
            Cliente: <strong className="text-slate-900 dark:text-white">{collectTarget?.customer_name}</strong> · Saldo:{' '}
            <strong>{formatPEN(collectTarget?.balance || 0)}</strong>
          </p>
          <div>
            <label className="block font-semibold mb-1">Monto a Cobrar (S/)</label>
            <input
              type="number"
              step="0.01"
              min="0.01"
              max={collectTarget?.balance}
              required
              value={collectAmount}
              onChange={(e) => setCollectAmount(e.target.value)}
              className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-3 py-2 font-bold"
            />
          </div>
          <div>
            <label className="block font-semibold mb-1">Medio de Cobro</label>
            <select
              value={collectMethod}
              onChange={(e) => setCollectMethod(e.target.value)}
              className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-3 py-2"
            >
              <option value="CASH">Efectivo (ingresa a Gaveta)</option>
              <option value="YAPE">Yape</option>
              <option value="PLIN">Plin</option>
              <option value="CARD_POS">Tarjeta</option>
              <option value="TRANSFER">Transferencia</option>
            </select>
          </div>
          <div className="flex justify-end gap-2">
            <button
              type="button"
              onClick={() => setCollectTarget(null)}
              className="px-3 py-1.5 rounded-lg border border-slate-300 font-semibold"
            >
              Cancelar
            </button>
            <button
              type="submit"
              disabled={collecting}
              className="px-4 py-1.5 rounded-lg bg-emerald-600 hover:bg-emerald-700 text-white font-bold disabled:opacity-50"
            >
              {collecting ? 'Registrando...' : 'Confirmar Cobro'}
            </button>
          </div>
        </form>
      </Modal>
    </div>
  );
}
