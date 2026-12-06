import React, { useCallback, useEffect, useState } from 'react';
import { CheckCircle2, Download, Lock } from 'lucide-react';
import { formatDatePE, formatPEN, Modal, SemaphoreBadge } from '../../components/ui/DesignSystem';
import { useAppShared } from '../../core/context/AppSharedContext';
import { MdiModuleProps } from '../../core/mdi/types';
import { useMdiWindow } from '../../core/mdi/WindowManagerContext';
import DigemidCompliancePanel from './DigemidCompliancePanel';

type ReportSubMode =
  | 'SEMAPHORE'
  | 'KARDEX_LOTS'
  | 'PSYCHOTROPICS'
  | 'BLIND_COUNT'
  | 'INVARIANTS'
  | 'PROFITABILITY'
  | 'DIGEMID_COMPLIANCE';

export default function ReportsModule({ windowId, params }: MdiModuleProps) {
  const { warehouseId, currentUser, masters, dataVersion, broadcastDataChange, notify } = useAppShared();
  const { setDirty, setMeta } = useMdiWindow(windowId);

  const [repMode, setRepMode] = useState<ReportSubMode>(
    () => (params?.initialMode as ReportSubMode) || 'SEMAPHORE',
  );
  const [repLabId, setRepLabId] = useState<string>('');
  const [repIncludeZero, setRepIncludeZero] = useState<boolean>(false);
  const [repSemaphoreFilter, setRepSemaphoreFilter] = useState<string>('ALL');
  const [repOrderMode, setRepOrderMode] = useState<'FEFO' | 'FIFO'>('FEFO');
  const [filterProductId, setFilterProductId] = useState<number | undefined>(() =>
    params?.productId ? Number(params.productId) : undefined,
  );
  const [semaphoreRows, setSemaphoreRows] = useState<any[]>([]);
  const [kardexRows, setKardexRows] = useState<any[]>([]);
  const [psychoRows, setPsychoRows] = useState<any[]>([]);
  const [blindHideSystem, setBlindHideSystem] = useState<boolean>(true);
  const [physicalCounts, setPhysicalCounts] = useState<Record<string, string>>({});
  const [countHistory, setCountHistory] = useState<any[]>([]);
  const [applyCountModalOpen, setApplyCountModalOpen] = useState<boolean>(false);
  const [applyCountReason, setApplyCountReason] = useState<string>('Toma de inventario físico por lote');
  const [applyCountPin, setApplyCountPin] = useState<string>('');
  const [invariantsData, setInvariantsData] = useState<any>({ allHealthy: true, invariants: [] });
  const [auditLogRows, setAuditLogRows] = useState<any[]>([]);
  const [auditRestricted, setAuditRestricted] = useState<boolean>(false);
  const [reportErrors, setReportErrors] = useState<Partial<Record<ReportSubMode, string>>>({});
  const [kardexSearch, setKardexSearch] = useState<string>('');
  const [profitFromDate, setProfitFromDate] = useState<string>(
    () => `${new Date().toISOString().slice(0, 8)}01`,
  );
  const [profitToDate, setProfitToDate] = useState<string>(() => new Date().toISOString().slice(0, 10));
  const [profitData, setProfitData] = useState<any>({ summary: {}, byProduct: [], bySeller: [] });

  const loadReports = useCallback(async () => {
    const labParam = repLabId ? `&laboratoryId=${repLabId}` : '';
    const prodParam = filterProductId ? `&productId=${filterProductId}` : '';
    const nextErrors: Partial<Record<ReportSubMode, string>> = {};
    const readErr = async (res: Response, fallback: string) => {
      try {
        const body = await res.json();
        return body?.message || `${fallback} (HTTP ${res.status})`;
      } catch {
        return `${fallback} (HTTP ${res.status})`;
      }
    };
    try {
      const [semRes, karRes, psyRes, invRes, audRes, cntRes, profRes] = await Promise.all([
        fetch(
          `/api/reports/expiration-semaphore?warehouseId=${warehouseId}&includeZeroStock=${repIncludeZero}${labParam}`,
        ),
        fetch(
          `/api/reports/kardex-lots?warehouseId=${warehouseId}&orderMode=${repOrderMode}${prodParam}`,
        ),
        fetch('/api/reports/psychotropics'),
        fetch('/api/reports/invariants-check'),
        fetch('/api/reports/audit-log'),
        fetch(`/api/inventory/counts?warehouseId=${warehouseId}`),
        fetch(
          `/api/reports/profitability?warehouseId=${warehouseId}&from=${profitFromDate}&to=${profitToDate}`,
        ),
      ]);
      if (semRes.ok) {
        setSemaphoreRows(await semRes.json());
      } else {
        const msg = await readErr(semRes, 'No se pudo cargar el Semáforo de Vencimientos');
        nextErrors.SEMAPHORE = msg;
        nextErrors.BLIND_COUNT = msg;
      }

      if (karRes.ok) {
        setKardexRows(await karRes.json());
      } else {
        setKardexRows([]);
        nextErrors.KARDEX_LOTS = await readErr(karRes, 'No se pudo cargar el Kardex por Lote');
      }

      if (psyRes.ok) {
        setPsychoRows(await psyRes.json());
      } else if (psyRes.status === 403) {
        setPsychoRows([]);
        nextErrors.PSYCHOTROPICS = 'Acceso restringido: requiere rol Químico Farmacéutico o Administrador.';
      } else {
        setPsychoRows([]);
        nextErrors.PSYCHOTROPICS = await readErr(psyRes, 'No se pudo cargar el Padrón DIGEMID');
      }

      if (invRes.ok) {
        setInvariantsData(await invRes.json());
      } else {
        nextErrors.INVARIANTS = await readErr(invRes, 'No se pudieron verificar las invariantes contables');
      }

      if (audRes.ok) {
        setAuditRestricted(false);
        setAuditLogRows(await audRes.json());
      } else if (audRes.status === 403) {
        setAuditRestricted(true);
        setAuditLogRows([]);
      }

      if (cntRes.ok) {
        setCountHistory(await cntRes.json());
      } else if (!nextErrors.BLIND_COUNT) {
        nextErrors.BLIND_COUNT = await readErr(cntRes, 'No se pudo cargar el historial de conteos');
      }

      if (profRes.ok) {
        setProfitData(await profRes.json());
      } else {
        nextErrors.PROFITABILITY = await readErr(profRes, 'No se pudo cargar el reporte de rentabilidad');
      }
      setReportErrors(nextErrors);
    } catch {
      setReportErrors({
        SEMAPHORE: 'Error de conexión al cargar los reportes.',
        KARDEX_LOTS: 'Error de conexión al cargar el Kardex.',
        PSYCHOTROPICS: 'Error de conexión al cargar Psicotrópicos.',
        BLIND_COUNT: 'Error de conexión al cargar Conteo Ciego.',
        INVARIANTS: 'Error de conexión al cargar Invariantes.',
        PROFITABILITY: 'Error de conexión al cargar Rentabilidad.',
      });
    }
  }, [warehouseId, repLabId, repIncludeZero, repOrderMode, filterProductId, profitFromDate, profitToDate]);

  const countedEntries = semaphoreRows
    .map((r) => {
      const key = `${r.product_id}-${r.lot_id}`;
      const val = physicalCounts[key];
      if (val === undefined || val.trim() === '') return null;
      return {
        productId: Number(r.product_id),
        lotId: Number(r.lot_id),
        countedStockBase: Math.max(0, Number(val)),
      };
    })
    .filter((x): x is { productId: number; lotId: number; countedStockBase: number } => x !== null);

  const handleApplyBlindCount = async (e: React.FormEvent) => {
    e.preventDefault();
    if (countedEntries.length === 0) {
      notify('err', 'Ingrese al menos un conteo físico antes de aplicar.');
      return;
    }
    const res = await fetch('/api/inventory/counts/apply', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        warehouseId,
        laboratoryId: repLabId ? Number(repLabId) : null,
        blindCount: blindHideSystem,
        reason: applyCountReason,
        userId: currentUser?.id ?? 1,
        supervisorPin: applyCountPin.trim(),
        items: countedEntries,
      }),
    });
    const data = await res.json();
    if (res.ok) {
      notify(
        'ok',
        `Toma #${data.countId} aplicada (${data.itemsCounted} lotes): ${data.surplusItems} sobrante(s) IN_08 y ${data.shortageItems} faltante(s) OUT_09.`,
      );
      setPhysicalCounts({});
      setApplyCountModalOpen(false);
      setApplyCountPin('');
      broadcastDataChange();
    } else {
      notify('err', data.message || 'No se pudo aplicar la toma de inventario');
    }
  };

  useEffect(() => {
    loadReports();
  }, [loadReports, dataVersion]);

  useEffect(() => {
    const hasPendingCounts = Object.values(physicalCounts).some((v) => v.trim() !== '');
    setDirty(
      hasPendingCounts,
      'Tiene conteos físicos ingresados en la hoja de Toma de Inventario Ciego.',
    );
    const modeLabels: Record<ReportSubMode, string> = {
      SEMAPHORE: 'Semáforo de Vencimientos',
      KARDEX_LOTS: `Kardex (${repOrderMode})`,
      PSYCHOTROPICS: 'Psicotrópicos DIGEMID',
      BLIND_COUNT: 'Conteo Ciego',
      INVARIANTS: 'Auditoría e Invariantes',
      PROFITABILITY: 'Rentabilidad y Comisiones',
      DIGEMID_COMPLIANCE: 'Cumplimiento DIGEMID',
    };
    setMeta({ subtitle: modeLabels[repMode] });
  }, [physicalCounts, repMode, repOrderMode, setDirty, setMeta]);

  const handleDownloadSemaphoreExcel = async () => {
    const labParam = repLabId ? `&laboratoryId=${repLabId}` : '';
    const url = `/api/reports/expiration-semaphore/excel?warehouseId=${warehouseId}&includeZeroStock=${repIncludeZero}${labParam}`;
    try {
      const res = await fetch(url);
      if (!res.ok) {
        notify('err', 'No se pudo descargar el reporte Excel.');
        return;
      }
      const blob = await res.blob();
      const objUrl = URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = objUrl;
      a.download = 'Semaforo_Vencimientos_FEFO.xlsx';
      a.click();
      URL.revokeObjectURL(objUrl);
    } catch {
      notify('err', 'Error de red al exportar Excel.');
    }
  };

  return (
    <div className="h-full overflow-y-auto p-3 space-y-3 text-xs">
      <div className="bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl p-3 flex flex-wrap items-center justify-between gap-3 shadow-sm">
        <div className="flex flex-wrap items-center gap-1.5">
          <button
            type="button"
            onClick={() => setRepMode('SEMAPHORE')}
            className={`px-3 py-1.5 rounded-lg font-bold ${
              repMode === 'SEMAPHORE'
                ? 'bg-brand-600 text-white'
                : 'bg-slate-100 dark:bg-slate-700 text-slate-700 dark:text-slate-200'
            }`}
          >
            1. Semáforo de Vencimientos
          </button>
          <button
            type="button"
            onClick={() => setRepMode('KARDEX_LOTS')}
            className={`px-3 py-1.5 rounded-lg font-bold ${
              repMode === 'KARDEX_LOTS'
                ? 'bg-brand-600 text-white'
                : 'bg-slate-100 dark:bg-slate-700 text-slate-700 dark:text-slate-200'
            }`}
          >
            2. Kardex por Lote (FEFO / FIFO)
          </button>
          <button
            type="button"
            onClick={() => setRepMode('PSYCHOTROPICS')}
            className={`px-3 py-1.5 rounded-lg font-bold ${
              repMode === 'PSYCHOTROPICS'
                ? 'bg-violet-700 text-white'
                : 'bg-slate-100 dark:bg-slate-700 text-slate-700 dark:text-slate-200'
            }`}
          >
            3. Padrón DIGEMID Psicotrópicos
          </button>
          <button
            type="button"
            onClick={() => setRepMode('BLIND_COUNT')}
            className={`px-3 py-1.5 rounded-lg font-bold ${
              repMode === 'BLIND_COUNT'
                ? 'bg-brand-600 text-white'
                : 'bg-slate-100 dark:bg-slate-700 text-slate-700 dark:text-slate-200'
            }`}
          >
            4. Toma de Inventario (Conteo Ciego)
          </button>
          <button
            type="button"
            onClick={() => {
              setRepMode('INVARIANTS');
              loadReports();
            }}
            className={`px-3 py-1.5 rounded-lg font-bold ${
              repMode === 'INVARIANTS'
                ? 'bg-emerald-700 text-white'
                : 'bg-slate-100 dark:bg-slate-700 text-slate-700 dark:text-slate-200'
            }`}
          >
            5. Auditoría & 4 Invariantes
          </button>
          <button
            type="button"
            onClick={() => {
              setRepMode('PROFITABILITY');
              loadReports();
            }}
            className={`px-3 py-1.5 rounded-lg font-bold ${
              repMode === 'PROFITABILITY'
                ? 'bg-brand-600 text-white'
                : 'bg-slate-100 dark:bg-slate-700 text-slate-700 dark:text-slate-200'
            }`}
          >
            6. Rentabilidad & Comisiones
          </button>
          <button
            type="button"
            onClick={() => setRepMode('DIGEMID_COMPLIANCE')}
            className={`px-3 py-1.5 rounded-lg font-bold ${
              repMode === 'DIGEMID_COMPLIANCE'
                ? 'bg-brand-600 text-white'
                : 'bg-slate-100 dark:bg-slate-700 text-slate-700 dark:text-slate-200'
            }`}
          >
            7. Cumplimiento DIGEMID
          </button>
        </div>

        {repMode === 'SEMAPHORE' && (
          <div className="flex flex-wrap items-center gap-3">
            <select
              value={repLabId}
              onChange={(e) => setRepLabId(e.target.value)}
              className="bg-slate-50 dark:bg-slate-900 border border-slate-300 dark:border-slate-700 rounded-lg px-2.5 py-1.5 text-slate-900 dark:text-white"
            >
              <option value="">Todos los Laboratorios</option>
              {masters.laboratories?.map((l: any) => (
                <option key={l.id} value={l.id}>
                  {l.name}
                </option>
              ))}
            </select>
            <label className="flex items-center gap-1.5 text-slate-700 dark:text-slate-300 font-medium cursor-pointer">
              <input
                type="checkbox"
                checked={repIncludeZero}
                onChange={(e) => setRepIncludeZero(e.target.checked)}
              />
              Incluir Stock 0
            </label>
            <button
              type="button"
              onClick={handleDownloadSemaphoreExcel}
              className="px-3 py-1.5 rounded-lg bg-emerald-700 hover:bg-emerald-800 text-white font-bold flex items-center gap-1.5 shadow-sm"
            >
              <Download className="w-3.5 h-3.5" /> Exportar Excel (.xlsx)
            </button>
          </div>
        )}

        {repMode === 'KARDEX_LOTS' && (
          <div className="flex flex-wrap items-center gap-2">
            {filterProductId && (
              <button
                type="button"
                onClick={() => setFilterProductId(undefined)}
                className="px-2 py-1 rounded bg-amber-100 text-amber-900 font-bold text-[11px]"
              >
                Filtro Prod #{filterProductId} ✕
              </button>
            )}
            <input
              type="search"
              value={kardexSearch}
              onChange={(e) => setKardexSearch(e.target.value)}
              placeholder="Buscar producto, SKU, lote o doc..."
              aria-label="Buscar movimientos en Kardex"
              className="w-56 bg-slate-50 dark:bg-slate-900 border border-slate-300 dark:border-slate-700 rounded-lg px-2.5 py-1.5 text-slate-900 dark:text-white"
            />
            <span className="text-slate-600 dark:text-slate-400 font-semibold">Orden de Lotes:</span>
            <button
              type="button"
              onClick={() => setRepOrderMode('FEFO')}
              className={`px-2.5 py-1 rounded-lg font-bold ${
                repOrderMode === 'FEFO'
                  ? 'bg-brand-600 text-white'
                  : 'bg-slate-100 dark:bg-slate-700 text-slate-700 dark:text-slate-200'
              }`}
            >
              Modo 1: FEFO (Vence Primero)
            </button>
            <button
              type="button"
              onClick={() => setRepOrderMode('FIFO')}
              className={`px-2.5 py-1 rounded-lg font-bold ${
                repOrderMode === 'FIFO'
                  ? 'bg-brand-600 text-white'
                  : 'bg-slate-100 dark:bg-slate-700 text-slate-700 dark:text-slate-200'
              }`}
            >
              Modo 2: FIFO (Ingresó Primero)
            </button>
          </div>
        )}
      </div>

      {reportErrors[repMode] && (
        <div
          role="alert"
          className="bg-amber-50 dark:bg-amber-950/50 border border-amber-300 dark:border-amber-800 text-amber-900 dark:text-amber-200 rounded-xl px-4 py-2.5 text-xs font-semibold flex items-center justify-between gap-3"
        >
          <span>{reportErrors[repMode]}</span>
          <button
            type="button"
            onClick={loadReports}
            className="px-2.5 py-1 rounded-lg bg-amber-600 text-white font-bold hover:bg-amber-700 shrink-0"
          >
            Reintentar
          </button>
        </div>
      )}

      {repMode === 'SEMAPHORE' && (
        <div className="space-y-3">
          <div className="grid grid-cols-2 sm:grid-cols-5 gap-2.5">
            {[
              {
                key: 'ALL',
                label: 'Total Lotes',
                count: semaphoreRows.length,
                cls: 'bg-white dark:bg-slate-800 border-slate-300 dark:border-slate-700 text-slate-900 dark:text-white',
              },
              {
                key: 'VENCIDO',
                label: 'Vencidos (< 0 días)',
                count: semaphoreRows.filter((r) => r.semaphore === 'VENCIDO').length,
                cls: 'bg-red-50 dark:bg-red-950/60 border-red-300 dark:border-red-800 text-red-900 dark:text-red-200',
              },
              {
                key: 'ROJO_30',
                label: 'Críticos (≤ 30 días)',
                count: semaphoreRows.filter((r) => r.semaphore === 'ROJO_30').length,
                cls: 'bg-orange-50 dark:bg-orange-950/60 border-orange-300 dark:border-orange-800 text-orange-900 dark:text-orange-200',
              },
              {
                key: 'AMARILLO_90',
                label: 'Alerta (31–90 días)',
                count: semaphoreRows.filter((r) => r.semaphore === 'AMARILLO_90').length,
                cls: 'bg-amber-50 dark:bg-amber-950/60 border-amber-300 dark:border-amber-800 text-amber-900 dark:text-amber-200',
              },
              {
                key: 'VERDE',
                label: 'Vigentes (> 90 días)',
                count: semaphoreRows.filter((r) => r.semaphore === 'VERDE').length,
                cls: 'bg-emerald-50 dark:bg-emerald-950/60 border-emerald-300 dark:border-emerald-800 text-emerald-900 dark:text-emerald-200',
              },
            ].map((card) => (
              <button
                key={card.key}
                type="button"
                onClick={() => setRepSemaphoreFilter(card.key)}
                className={`p-2.5 rounded-xl border text-left transition shadow-sm ${card.cls} ${
                  repSemaphoreFilter === card.key ? 'ring-2 ring-brand-600' : ''
                }`}
              >
                <div className="text-[11px] font-bold uppercase opacity-80">{card.label}</div>
                <div className="text-xl font-black tabular-nums mt-0.5">{card.count}</div>
              </button>
            ))}
          </div>

          <div className="bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl p-4 shadow-sm overflow-x-auto">
            <table className="w-full text-left border-collapse">
              <thead>
                <tr className="border-b border-slate-200 dark:border-slate-700 text-slate-500 dark:text-slate-400">
                  <th className="py-2 px-2">SKU</th>
                  <th className="py-2 px-2">Medicamento</th>
                  <th className="py-2 px-2">Laboratorio</th>
                  <th className="py-2 px-2">Lote</th>
                  <th className="py-2 px-2">Fecha Venc.</th>
                  <th className="py-2 px-2">Semáforo</th>
                  <th className="py-2 px-2 text-right">Stock Inicial</th>
                  <th className="py-2 px-2 text-right">Stock Actual</th>
                  <th className="py-2 px-2 text-right">COSP</th>
                  <th className="py-2 px-2 text-right">Valorizado</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-200 dark:divide-slate-700">
                {(() => {
                  const filteredSem = semaphoreRows.filter(
                    (r) => repSemaphoreFilter === 'ALL' || r.semaphore === repSemaphoreFilter,
                  );
                  if (filteredSem.length === 0) {
                    return (
                      <tr>
                        <td colSpan={10} className="py-6 text-center text-slate-500 dark:text-slate-400">
                          No se encontraron lotes que coincidan con los filtros seleccionados.
                        </td>
                      </tr>
                    );
                  }
                  return filteredSem.map((r) => (
                    <tr key={`${r.product_id}-${r.lot_id}`} className="hover:bg-slate-50 dark:hover:bg-slate-700/40">
                      <td className="py-2 px-2 font-mono">{r.sku}</td>
                      <td className="py-2 px-2 font-bold text-slate-900 dark:text-white">{r.product_name}</td>
                      <td className="py-2 px-2">{r.laboratory_name}</td>
                      <td className="py-2 px-2 font-mono font-bold text-brand-700 dark:text-amber-300">
                        {r.lot_code}
                      </td>
                      <td className="py-2 px-2 tabular-nums">{formatDatePE(r.expiration_date)}</td>
                      <td className="py-2 px-2">
                        <SemaphoreBadge semaphore={r.semaphore} days={r.days_to_expire} />
                      </td>
                      <td className="py-2 px-2 text-right tabular-nums">{r.stock_initial}</td>
                      <td className="py-2 px-2 text-right font-bold text-slate-900 dark:text-white tabular-nums">
                        {r.stock_base} {r.base_unit}
                      </td>
                      <td className="py-2 px-2 text-right font-mono tabular-nums">
                        S/ {Number(r.avg_cost).toFixed(4)}
                      </td>
                      <td className="py-2 px-2 text-right font-bold text-emerald-700 dark:text-emerald-400 tabular-nums">
                        {formatPEN(r.valued_stock)}
                      </td>
                    </tr>
                  ));
                })()}
              </tbody>
            </table>
          </div>
        </div>
      )}

      {repMode === 'KARDEX_LOTS' && (
        <div className="bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl p-4 shadow-sm overflow-x-auto">
          <table className="w-full text-left border-collapse">
            <thead>
              <tr className="border-b border-slate-200 dark:border-slate-700 text-slate-500 dark:text-slate-400">
                <th className="py-2 px-2">Fecha/Hora</th>
                <th className="py-2 px-2">Operación</th>
                <th className="py-2 px-2">Documento</th>
                <th className="py-2 px-2">Medicamento</th>
                <th className="py-2 px-2">Lote</th>
                <th className="py-2 px-2">Fec. Venc.</th>
                <th className="py-2 px-2 text-right">Mov.</th>
                <th className="py-2 px-2 text-right">Saldo Lote</th>
                <th className="py-2 px-2 text-right">Saldo Prod.</th>
                <th className="py-2 px-2">Usuario</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-200 dark:divide-slate-700">
              {(() => {
                const q = kardexSearch.trim().toLowerCase();
                const filteredKardex = q
                  ? kardexRows.filter((k) =>
                      [k.product_name, k.sku, k.lot_code, k.document_number, k.kardex_label, k.created_by_user]
                        .filter(Boolean)
                        .some((v) => String(v).toLowerCase().includes(q)),
                    )
                  : kardexRows;
                if (filteredKardex.length === 0) {
                  return (
                    <tr>
                      <td colSpan={10} className="py-6 text-center text-slate-500 dark:text-slate-400">
                        {q || filterProductId
                          ? 'No hay movimientos de Kardex que coincidan con el filtro aplicado.'
                          : 'Aún no hay movimientos registrados en el Kardex para este almacén.'}
                      </td>
                    </tr>
                  );
                }
                return filteredKardex.map((k) => (
                  <tr key={k.id} className="hover:bg-slate-50 dark:hover:bg-slate-700/40">
                    <td className="py-2 px-2 text-slate-500 tabular-nums">
                      {new Date(k.created_at).toLocaleString('es-PE')}
                    </td>
                    <td className="py-2 px-2">
                      <span
                        className={`px-2 py-0.5 rounded font-bold border ${
                          k.direction === 1
                            ? 'bg-emerald-50 text-emerald-800 border-emerald-300 dark:bg-emerald-950 dark:text-emerald-300 dark:border-emerald-700'
                            : 'bg-red-50 text-red-800 border-red-300 dark:bg-rose-950 dark:text-rose-300 dark:border-rose-700'
                        }`}
                      >
                        {k.kardex_label}
                      </span>
                    </td>
                    <td className="py-2 px-2 font-mono">{k.document_number}</td>
                    <td className="py-2 px-2 font-bold text-slate-900 dark:text-white">{k.product_name}</td>
                    <td className="py-2 px-2 font-mono font-bold text-brand-700 dark:text-amber-300">
                      {k.lot_code}
                    </td>
                    <td className="py-2 px-2 tabular-nums">{formatDatePE(k.expiration_date)}</td>
                    <td
                      className={`py-2 px-2 text-right font-extrabold tabular-nums ${
                        k.direction === 1
                          ? 'text-emerald-700 dark:text-emerald-400'
                          : 'text-red-700 dark:text-rose-400'
                      }`}
                    >
                      {k.direction === 1 ? `+${k.quantity_base}` : `-${k.quantity_base}`}
                    </td>
                    <td className="py-2 px-2 text-right font-mono font-bold text-slate-900 dark:text-white tabular-nums">
                      {k.lot_balance_after}
                    </td>
                    <td className="py-2 px-2 text-right font-mono text-slate-600 dark:text-slate-300 tabular-nums">
                      {k.product_balance_after}
                    </td>
                    <td className="py-2 px-2 text-slate-500">{k.created_by_user}</td>
                  </tr>
                ));
              })()}
            </tbody>
          </table>
        </div>
      )}

      {repMode === 'PSYCHOTROPICS' && (
        <div className="bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl p-4 shadow-sm overflow-x-auto">
          <h3 className="text-sm font-bold text-violet-800 dark:text-violet-300 mb-3">
            Libro Oficial de Control de Psicotrópicos y Estupefacientes (DIGEMID)
          </h3>
          <table className="w-full text-left border-collapse">
            <thead>
              <tr className="border-b border-slate-200 dark:border-slate-700 text-slate-500 dark:text-slate-400">
                <th className="py-2 px-2">Fecha</th>
                <th className="py-2 px-2">Comprobante</th>
                <th className="py-2 px-2">Medicamento Fiscalizado</th>
                <th className="py-2 px-2 text-right">Cant. Base</th>
                <th className="py-2 px-2">Médico Prescriptor (CMP)</th>
                <th className="py-2 px-2">N° Receta</th>
                <th className="py-2 px-2">Paciente</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-200 dark:divide-slate-700">
              {psychoRows.length === 0 ? (
                <tr>
                  <td colSpan={7} className="py-6 text-center text-slate-500 dark:text-slate-400">
                    No existen dispensaciones de medicamentos psicotrópicos registradas aún.
                  </td>
                </tr>
              ) : (
                psychoRows.map((pr) => (
                  <tr key={pr.id}>
                    <td className="py-2 px-2 tabular-nums">
                      {new Date(pr.created_at).toLocaleString('es-PE')}
                    </td>
                    <td className="py-2 px-2 font-mono font-bold text-slate-900 dark:text-white">
                      {pr.sale_document}
                    </td>
                    <td className="py-2 px-2 font-bold text-violet-800 dark:text-violet-300">
                      {pr.product_name}
                    </td>
                    <td className="py-2 px-2 text-right font-bold tabular-nums">{pr.quantity_base}</td>
                    <td className="py-2 px-2">
                      CMP {pr.cmp_number} — {pr.doctor_name}
                    </td>
                    <td className="py-2 px-2 font-mono font-bold text-brand-700 dark:text-amber-300">
                      {pr.prescription_code}
                    </td>
                    <td className="py-2 px-2">{pr.patient_name}</td>
                  </tr>
                ))
              )}
            </tbody>
          </table>
        </div>
      )}

      {repMode === 'BLIND_COUNT' && (
        <div className="space-y-3">
          <div className="bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl p-4 shadow-sm space-y-3 overflow-x-auto">
            <div className="flex flex-wrap items-center justify-between gap-2 border-b border-slate-200 dark:border-slate-700 pb-2.5">
              <div>
                <h3 className="text-sm font-bold text-slate-900 dark:text-white">
                  Hoja de Toma de Inventario Físico por Lote (Conteo Ciego)
                </h3>
                <p className="text-[11px] text-slate-500 dark:text-slate-400">
                  El modo ciego oculta el saldo del sistema para evitar sesgos durante el conteo en anaquel.
                </p>
              </div>
              <div className="flex flex-wrap items-center gap-2">
                <label className="flex items-center gap-2 px-3 py-1.5 rounded-lg bg-brand-50 dark:bg-slate-900 border border-brand-200 dark:border-slate-700 font-bold text-brand-800 dark:text-brand-200 cursor-pointer">
                  <input
                    type="checkbox"
                    checked={blindHideSystem}
                    onChange={(e) => setBlindHideSystem(e.target.checked)}
                  />
                  Modo Conteo Ciego (Ocultar Stock Sistema)
                </label>
                <button
                  type="button"
                  disabled={countedEntries.length === 0}
                  onClick={() => {
                    setApplyCountPin('');
                    setApplyCountModalOpen(true);
                  }}
                  className={`px-3 py-1.5 rounded-lg font-bold inline-flex items-center gap-1.5 shadow-sm ${
                    countedEntries.length > 0
                      ? 'bg-emerald-700 hover:bg-emerald-800 text-white'
                      : 'bg-slate-200 text-slate-500 dark:bg-slate-700 dark:text-slate-400 cursor-not-allowed'
                  }`}
                >
                  <CheckCircle2 className="w-3.5 h-3.5" />
                  Aplicar Inventario en BD ({countedEntries.length} contados)
                </button>
              </div>
            </div>

            <table className="w-full text-left border-collapse">
              <thead>
                <tr className="border-b border-slate-200 dark:border-slate-700 text-slate-500 dark:text-slate-400">
                  <th className="py-2 px-2">SKU</th>
                  <th className="py-2 px-2">Medicamento</th>
                  <th className="py-2 px-2">Laboratorio</th>
                  <th className="py-2 px-2">Lote</th>
                  <th className="py-2 px-2">Vencimiento</th>
                  <th className="py-2 px-2 text-right">Stock Sistema</th>
                  <th className="py-2 px-2 text-right">Conteo Físico (Anaquel)</th>
                  <th className="py-2 px-2 text-right">Diferencia</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-200 dark:divide-slate-700">
                {semaphoreRows.length === 0 && (
                  <tr>
                    <td colSpan={8} className="py-6 text-center text-slate-500 dark:text-slate-400">
                      No hay lotes con stock disponible en este almacén para contar.
                    </td>
                  </tr>
                )}
                {semaphoreRows.map((r) => {
                  const key = `${r.product_id}-${r.lot_id}`;
                  const countedStr = physicalCounts[key] ?? '';
                  const hasCount = countedStr !== '';
                  const diff = hasCount ? Number(countedStr) - Number(r.stock_base) : 0;
                  return (
                    <tr key={key} className="hover:bg-slate-50 dark:hover:bg-slate-700/40">
                      <td className="py-2 px-2 font-mono">{r.sku}</td>
                      <td className="py-2 px-2 font-bold text-slate-900 dark:text-white">{r.product_name}</td>
                      <td className="py-2 px-2">{r.laboratory_name}</td>
                      <td className="py-2 px-2 font-mono font-bold text-brand-700 dark:text-amber-300">
                        {r.lot_code}
                      </td>
                      <td className="py-2 px-2 tabular-nums">{formatDatePE(r.expiration_date)}</td>
                      <td className="py-2 px-2 text-right font-mono tabular-nums">
                        {blindHideSystem ? (
                          <span className="px-2 py-0.5 rounded bg-slate-100 dark:bg-slate-700 text-slate-500 font-sans text-[11px]">
                            OCULTO (CIEGO)
                          </span>
                        ) : (
                          <b>
                            {r.stock_base} {r.base_unit}
                          </b>
                        )}
                      </td>
                      <td className="py-2 px-2 text-right">
                        <input
                          type="number"
                          min={0}
                          value={countedStr}
                          onChange={(e) =>
                            setPhysicalCounts({ ...physicalCounts, [key]: e.target.value })
                          }
                          placeholder="Contar..."
                          className="w-24 bg-slate-50 dark:bg-slate-900 border border-slate-300 dark:border-slate-600 rounded px-2 py-1 text-right font-bold tabular-nums text-slate-900 dark:text-white"
                        />
                      </td>
                      <td className="py-2 px-2 text-right font-mono font-bold tabular-nums">
                        {blindHideSystem || !hasCount ? (
                          '—'
                        ) : diff === 0 ? (
                          <span className="text-emerald-700 dark:text-emerald-400">CUADRADO (0)</span>
                        ) : diff > 0 ? (
                          <span className="text-brand-700 dark:text-brand-300">
                            +{diff} (Sobrante → Reaj. 08)
                          </span>
                        ) : (
                          <span className="text-red-700 dark:text-red-400">
                            {diff} (Faltante → Reaj. 09)
                          </span>
                        )}
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>

          <div className="bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl p-4 shadow-sm overflow-x-auto">
            <h3 className="text-sm font-bold text-slate-900 dark:text-white mb-2">
              Historial de Tomas de Inventario Aplicadas
            </h3>
            {countHistory.length === 0 ? (
              <p className="text-xs text-slate-500 py-3">No se han aplicado tomas de inventario aún.</p>
            ) : (
              <table className="w-full text-left border-collapse">
                <thead>
                  <tr className="border-b border-slate-200 dark:border-slate-700 text-slate-500">
                    <th className="py-1.5 px-2">N° Toma</th>
                    <th className="py-1.5 px-2">Fecha</th>
                    <th className="py-1.5 px-2">Almacén</th>
                    <th className="py-1.5 px-2">Responsable</th>
                    <th className="py-1.5 px-2 text-right">Lotes Contados</th>
                    <th className="py-1.5 px-2 text-right">Sobrantes (08)</th>
                    <th className="py-1.5 px-2 text-right">Faltantes (09)</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-200 dark:divide-slate-700">
                  {countHistory.map((c) => (
                    <tr key={c.id}>
                      <td className="py-1.5 px-2 font-mono font-bold">#{c.id}</td>
                      <td className="py-1.5 px-2 tabular-nums">
                        {new Date(c.created_at).toLocaleString('es-PE')}
                      </td>
                      <td className="py-1.5 px-2">{c.warehouse_name}</td>
                      <td className="py-1.5 px-2">{c.created_by_name}</td>
                      <td className="py-1.5 px-2 text-right tabular-nums font-bold">{c.total_items}</td>
                      <td className="py-1.5 px-2 text-right tabular-nums font-bold text-emerald-700 dark:text-emerald-400">
                        +{c.total_surplus}
                      </td>
                      <td className="py-1.5 px-2 text-right tabular-nums font-bold text-red-700 dark:text-rose-400">
                        {c.total_shortage}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            )}
          </div>
        </div>
      )}

      {repMode === 'INVARIANTS' && (
        <div className="space-y-3">
          <div className="bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl p-4 shadow-sm space-y-3">
            <div className="flex items-center justify-between border-b border-slate-200 dark:border-slate-700 pb-2">
              <div>
                <h3 className="text-sm font-bold text-slate-900 dark:text-white">
                  Verificador en Tiempo Real de las 4 Invariantes Contables (Motor FEFO & Kardex)
                </h3>
                <p className="text-[11px] text-slate-500">
                  Garantiza que no exista ningún descuadre entre stock general, lotes, Kardex inmutable y ventas.
                </p>
              </div>
              <span
                className={`px-3 py-1 rounded-lg font-extrabold text-xs border ${
                  invariantsData.allHealthy
                    ? 'bg-emerald-50 text-emerald-800 border-emerald-300 dark:bg-emerald-950 dark:text-emerald-200 dark:border-emerald-700'
                    : 'bg-red-50 text-red-800 border-red-300'
                }`}
              >
                {invariantsData.allHealthy
                  ? '✓ 4/4 INVARIANTES ÍNTEGRAS (0 DESCUADRES)'
                  : '⚠ DESCUADRE DETECTADO'}
              </span>
            </div>

            <div className="grid grid-cols-1 md:grid-cols-2 gap-2.5">
              {invariantsData.invariants?.map((inv: any) => (
                <div
                  key={inv.code}
                  className={`p-3 rounded-xl border flex items-start justify-between gap-3 ${
                    inv.passed
                      ? 'bg-emerald-50/50 dark:bg-slate-900 border-emerald-200 dark:border-emerald-800'
                      : 'bg-red-50 dark:bg-red-950/60 border-red-300'
                  }`}
                >
                  <div>
                    <div className="font-mono font-bold text-xs text-slate-900 dark:text-white">
                      {inv.code}
                    </div>
                    <div className="text-xs text-slate-600 dark:text-slate-300 mt-0.5">
                      {inv.description}
                    </div>
                  </div>
                  <span
                    className={`px-2 py-0.5 rounded text-[11px] font-bold shrink-0 ${
                      inv.passed
                        ? 'bg-emerald-100 text-emerald-900 dark:bg-emerald-900 dark:text-emerald-100'
                        : 'bg-red-200 text-red-900'
                    }`}
                  >
                    {inv.passed ? 'OK (0 dif)' : `${inv.discrepancyCount} dif`}
                  </span>
                </div>
              ))}
            </div>
          </div>

          <div className="bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl p-4 shadow-sm overflow-x-auto">
            <h3 className="text-sm font-bold text-slate-900 dark:text-white mb-3">
              Bitácora de Auditoría Inmutable (audit_log JSONB — Operaciones Autorizadas con PIN)
            </h3>
            {auditLogRows.length === 0 ? (
              <p className="text-xs text-slate-500 py-4 text-center">
                {auditRestricted
                  ? 'Acceso restringido: requiere rol Químico Farmacéutico o Administrador para consultar la bitácora.'
                  : 'Aún no hay operaciones sensibles registradas. Emita una Nota de Crédito o un Reajuste de Salida (09) con PIN para ver el registro JSONB.'}
              </p>
            ) : (
              <table className="w-full text-left border-collapse">
                <thead>
                  <tr className="border-b border-slate-200 dark:border-slate-700 text-slate-500">
                    <th className="py-2 px-2">Fecha/Hora</th>
                    <th className="py-2 px-2">Acción</th>
                    <th className="py-2 px-2">Entidad / ID</th>
                    <th className="py-2 px-2">Operador</th>
                    <th className="py-2 px-2">Autorizado por (PIN)</th>
                    <th className="py-2 px-2">Valor Anterior → Valor Nuevo (JSONB)</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-200 dark:divide-slate-700">
                  {auditLogRows.map((a) => (
                    <tr key={a.id}>
                      <td className="py-2 px-2 tabular-nums">
                        {new Date(a.created_at).toLocaleString('es-PE')}
                      </td>
                      <td className="py-2 px-2 font-mono font-bold text-brand-700 dark:text-brand-300">
                        {a.action}
                      </td>
                      <td className="py-2 px-2 font-mono">
                        {a.entity_table} #{a.entity_id}
                      </td>
                      <td className="py-2 px-2">{a.operator_username}</td>
                      <td className="py-2 px-2 font-bold text-emerald-700 dark:text-emerald-400">
                        {a.supervisor_name || a.supervisor_username}
                      </td>
                      <td className="py-2 px-2 font-mono text-[11px] text-slate-600 dark:text-slate-300">
                        <div>Ant: {a.old_value_json}</div>
                        <div className="text-slate-900 dark:text-white font-semibold">
                          Nvo: {a.new_value_json}
                        </div>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            )}
          </div>
        </div>
      )}

      {repMode === 'DIGEMID_COMPLIANCE' && <DigemidCompliancePanel />}

      {repMode === 'PROFITABILITY' && (
        <div className="space-y-4">
          <div className="bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl p-4 shadow-sm flex flex-wrap items-end justify-between gap-3">
            <div>
              <h3 className="text-sm font-bold text-slate-900 dark:text-white">
                Rentabilidad Real (Ventas Netas vs COSP) y Comisiones por Vendedor
              </h3>
              <p className="text-[11px] text-slate-500">
                Calculado sobre ventas emitidas excluyendo comprobantes anulados y Notas de Crédito.
              </p>
            </div>
            <div className="flex items-end gap-2 text-xs">
              <div>
                <label className="block font-semibold text-slate-500 mb-0.5">Desde</label>
                <input
                  type="date"
                  value={profitFromDate}
                  onChange={(e) => setProfitFromDate(e.target.value)}
                  className="rounded-lg border border-slate-300 dark:border-slate-600 bg-slate-50 dark:bg-slate-900 px-2.5 py-1.5"
                />
              </div>
              <div>
                <label className="block font-semibold text-slate-500 mb-0.5">Hasta</label>
                <input
                  type="date"
                  value={profitToDate}
                  onChange={(e) => setProfitToDate(e.target.value)}
                  className="rounded-lg border border-slate-300 dark:border-slate-600 bg-slate-50 dark:bg-slate-900 px-2.5 py-1.5"
                />
              </div>
              <button
                type="button"
                onClick={loadReports}
                className="rounded-lg bg-brand-600 text-white px-3 py-1.5 font-bold hover:bg-brand-700"
              >
                Actualizar
              </button>
            </div>
          </div>

          <div className="grid grid-cols-2 lg:grid-cols-5 gap-3">
            <div className="bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl p-3">
              <div className="text-[11px] font-bold text-slate-500">Ventas Netas ({profitData.summary?.salesCount ?? 0})</div>
              <div className="text-lg font-extrabold text-slate-900 dark:text-white tabular-nums mt-0.5">
                {formatPEN(profitData.summary?.netSales ?? 0)}
              </div>
            </div>
            <div className="bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl p-3">
              <div className="text-[11px] font-bold text-slate-500">Costo COSP</div>
              <div className="text-lg font-extrabold text-slate-700 dark:text-slate-300 tabular-nums mt-0.5">
                {formatPEN(profitData.summary?.costOfSales ?? 0)}
              </div>
            </div>
            <div className="bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl p-3">
              <div className="text-[11px] font-bold text-slate-500">Utilidad Bruta</div>
              <div className="text-lg font-extrabold text-emerald-700 dark:text-emerald-400 tabular-nums mt-0.5">
                {formatPEN(profitData.summary?.grossProfit ?? 0)}
              </div>
            </div>
            <div className="bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl p-3">
              <div className="text-[11px] font-bold text-slate-500">Margen Bruto (%)</div>
              <div className="text-lg font-extrabold text-brand-700 dark:text-brand-400 tabular-nums mt-0.5">
                {Number(profitData.summary?.grossMarginPct ?? 0).toFixed(2)}%
              </div>
            </div>
            <div className="bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl p-3">
              <div className="text-[11px] font-bold text-slate-500">Incentivos Vendedores</div>
              <div className="text-lg font-extrabold text-amber-700 dark:text-amber-400 tabular-nums mt-0.5">
                {formatPEN(profitData.summary?.totalIncentives ?? 0)}
              </div>
            </div>
          </div>

          <div className="grid grid-cols-1 xl:grid-cols-12 gap-4">
            <div className="xl:col-span-7 bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl p-4 shadow-sm overflow-x-auto">
              <h4 className="text-xs font-bold text-slate-900 dark:text-white mb-2">
                Rentabilidad por Producto (Top 50)
              </h4>
              <table className="w-full text-xs">
                <thead className="bg-slate-50 dark:bg-slate-900 text-slate-500">
                  <tr>
                    <th className="py-1.5 px-2 text-left">Producto</th>
                    <th className="py-1.5 px-2 text-right">Unid. Base</th>
                    <th className="py-1.5 px-2 text-right">Venta</th>
                    <th className="py-1.5 px-2 text-right">COSP</th>
                    <th className="py-1.5 px-2 text-right">Utilidad</th>
                    <th className="py-1.5 px-2 text-right">Margen</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-200 dark:divide-slate-700">
                  {(profitData.byProduct || []).map((p: any) => (
                    <tr key={p.product_id}>
                      <td className="py-1.5 px-2">
                        <div className="font-bold">{p.product_name}</div>
                        <div className="text-[10px] text-slate-500 font-mono">{p.sku}</div>
                      </td>
                      <td className="py-1.5 px-2 text-right tabular-nums">{p.units_sold_base}</td>
                      <td className="py-1.5 px-2 text-right tabular-nums">{formatPEN(p.net_sales)}</td>
                      <td className="py-1.5 px-2 text-right tabular-nums text-slate-500">{formatPEN(p.cost_of_sales)}</td>
                      <td className="py-1.5 px-2 text-right tabular-nums font-bold text-emerald-700 dark:text-emerald-400">
                        {formatPEN(p.gross_profit)}
                      </td>
                      <td className="py-1.5 px-2 text-right tabular-nums font-bold">
                        {Number(p.gross_margin_pct ?? 0).toFixed(1)}%
                      </td>
                    </tr>
                  ))}
                  {(!profitData.byProduct || profitData.byProduct.length === 0) && (
                    <tr>
                      <td colSpan={6} className="py-4 text-center text-slate-500">
                        Sin ventas registradas en el rango seleccionado.
                      </td>
                    </tr>
                  )}
                </tbody>
              </table>
            </div>

            <div className="xl:col-span-5 bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl p-4 shadow-sm overflow-x-auto">
              <h4 className="text-xs font-bold text-slate-900 dark:text-white mb-2">
                Desempeño &amp; Comisiones por Vendedor
              </h4>
              <table className="w-full text-xs">
                <thead className="bg-slate-50 dark:bg-slate-900 text-slate-500">
                  <tr>
                    <th className="py-1.5 px-2 text-left">Vendedor</th>
                    <th className="py-1.5 px-2 text-right">Ventas</th>
                    <th className="py-1.5 px-2 text-right">Total</th>
                    <th className="py-1.5 px-2 text-right">Utilidad</th>
                    <th className="py-1.5 px-2 text-right">Comisión</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-200 dark:divide-slate-700">
                  {(profitData.bySeller || []).map((s: any) => (
                    <tr key={s.seller_id}>
                      <td className="py-1.5 px-2">
                        <div className="font-bold">{s.seller_name}</div>
                        <div className="text-[10px] text-slate-500">@{s.seller_username}</div>
                      </td>
                      <td className="py-1.5 px-2 text-right tabular-nums">{s.sales_count}</td>
                      <td className="py-1.5 px-2 text-right tabular-nums">{formatPEN(s.total_sold)}</td>
                      <td className="py-1.5 px-2 text-right tabular-nums text-emerald-700 dark:text-emerald-400 font-bold">
                        {formatPEN(s.gross_profit)}
                      </td>
                      <td className="py-1.5 px-2 text-right tabular-nums font-extrabold text-amber-700 dark:text-amber-400">
                        {formatPEN(s.commissions_earned)}
                      </td>
                    </tr>
                  ))}
                  {(!profitData.bySeller || profitData.bySeller.length === 0) && (
                    <tr>
                      <td colSpan={5} className="py-4 text-center text-slate-500">
                        Sin ventas registradas por vendedor en este período.
                      </td>
                    </tr>
                  )}
                </tbody>
              </table>
            </div>
          </div>
        </div>
      )}

      <Modal
        open={applyCountModalOpen}
        title="Confirmar Aplicación de Toma de Inventario Físico"
        subtitle={`Se procesarán ${countedEntries.length} lote(s) contados y se generarán ajustes 08/09 automáticos`}
        onClose={() => setApplyCountModalOpen(false)}
      >
        <form onSubmit={handleApplyBlindCount} className="space-y-3 text-xs">
          <div>
            <label className="text-slate-700 dark:text-slate-300 font-bold block mb-1">
              Motivo / Observación de Toma *
            </label>
            <input
              type="text"
              required
              value={applyCountReason}
              onChange={(e) => setApplyCountReason(e.target.value)}
              className="w-full bg-slate-50 dark:bg-slate-900 border border-slate-300 dark:border-slate-700 rounded-lg px-3 py-2"
            />
          </div>
          <div>
            <label className="text-slate-700 dark:text-slate-300 font-bold flex items-center gap-1 mb-1">
              <Lock className="w-3.5 h-3.5 text-brand-600" />
              PIN de Autorización Q.F. / Supervisor *
            </label>
            <input
              type="password"
              required
              autoFocus
              value={applyCountPin}
              onChange={(e) => setApplyCountPin(e.target.value)}
              placeholder="PIN de supervisor"
              className="w-full bg-slate-50 dark:bg-slate-900 border border-slate-300 dark:border-slate-700 rounded-lg px-3 py-2 font-mono"
            />
          </div>
          <div className="flex justify-end gap-2 pt-2 border-t border-slate-200 dark:border-slate-700">
            <button
              type="button"
              onClick={() => setApplyCountModalOpen(false)}
              className="px-3 py-1.5 rounded-lg border border-slate-300 font-semibold"
            >
              Cancelar
            </button>
            <button
              type="submit"
              className="px-4 py-1.5 rounded-lg bg-emerald-700 hover:bg-emerald-800 text-white font-bold"
            >
              Aplicar Inventario y Grabar Kardex
            </button>
          </div>
        </form>
      </Modal>
    </div>
  );
}
