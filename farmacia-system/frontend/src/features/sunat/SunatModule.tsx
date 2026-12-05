import React, { useCallback, useEffect, useState } from 'react';
import {
  AlertTriangle,
  CheckCircle2,
  Clock,
  Code2,
  Copy,
  Download,
  FileCheck2,
  FileSpreadsheet,
  Info,
  Play,
  Printer,
  RefreshCw,
  Send,
  XCircle,
} from 'lucide-react';
import ThermalTicket80mmModal from '../../components/receipt/ThermalTicket80mmModal';
import {
  ErrorState,
  formatDatePE,
  formatPEN,
  Modal,
  SkeletonRows,
} from '../../components/ui/DesignSystem';
import { useAppShared } from '../../core/context/AppSharedContext';
import { MdiModuleProps } from '../../core/mdi/types';

interface SunatSummary {
  pending: number;
  sent: number;
  accepted: number;
  observed: number;
  rejected: number;
  total: number;
  workerEnabled: boolean;
  maxRetries: number;
}

interface SunatSubmissionRow {
  id: number;
  branch_id: number;
  kind: 'DOCUMENT' | 'DAILY_SUMMARY' | 'VOID_COMMUNICATION';
  reference_date: string;
  xml_filename: string;
  xml_hash: string | null;
  ticket: string | null;
  cdr_code: string | null;
  cdr_description: string | null;
  status: 'PENDING' | 'SENT' | 'ACCEPTED' | 'OBSERVED' | 'REJECTED';
  retry_count: number;
  last_sent_at: string | null;
  created_at: string;
  documents_summary: string;
  primary_sale_id: number | null;
  customer_summary: string;
  total_amount: number;
  item_count: number;
}

function SunatStatusBadge({ status, cdrCode }: { status: string; cdrCode?: string | null }) {
  const codeText = cdrCode ? ` · ${cdrCode}` : '';
  if (status === 'ACCEPTED') {
    return (
      <span className="inline-flex items-center gap-1 px-2 py-0.5 text-[11px] font-bold rounded border bg-emerald-50 text-emerald-800 border-emerald-300 dark:bg-emerald-950/80 dark:text-emerald-200 dark:border-emerald-700 tabular-nums">
        <CheckCircle2 className="w-3 h-3 shrink-0" />
        ACEPTADO{codeText}
      </span>
    );
  }
  if (status === 'REJECTED') {
    return (
      <span className="inline-flex items-center gap-1 px-2 py-0.5 text-[11px] font-bold rounded border bg-red-50 text-red-800 border-red-300 dark:bg-red-950/80 dark:text-red-200 dark:border-red-700 tabular-nums">
        <XCircle className="w-3 h-3 shrink-0" />
        RECHAZADO{codeText}
      </span>
    );
  }
  if (status === 'OBSERVED') {
    return (
      <span className="inline-flex items-center gap-1 px-2 py-0.5 text-[11px] font-bold rounded border bg-amber-50 text-amber-800 border-amber-300 dark:bg-amber-950/80 dark:text-amber-200 dark:border-amber-700 tabular-nums">
        <AlertTriangle className="w-3 h-3 shrink-0" />
        OBSERVADO{codeText}
      </span>
    );
  }
  if (status === 'SENT') {
    return (
      <span className="inline-flex items-center gap-1 px-2 py-0.5 text-[11px] font-bold rounded border bg-sky-50 text-sky-800 border-sky-300 dark:bg-sky-950/80 dark:text-sky-200 dark:border-sky-700 tabular-nums">
        <Send className="w-3 h-3 shrink-0" />
        ENVIADO
      </span>
    );
  }
  return (
    <span className="inline-flex items-center gap-1 px-2 py-0.5 text-[11px] font-bold rounded border bg-slate-100 text-slate-800 border-slate-300 dark:bg-slate-800 dark:text-slate-200 dark:border-slate-600 tabular-nums">
      <Clock className="w-3 h-3 shrink-0" />
      PENDIENTE
    </span>
  );
}

function kindLabel(kind: string): string {
  switch (kind) {
    case 'DOCUMENT':
      return 'Comprobante';
    case 'DAILY_SUMMARY':
      return 'Resumen Diario';
    case 'VOID_COMMUNICATION':
      return 'Com. Baja';
    default:
      return kind;
  }
}

export default function SunatModule({ isVisible }: MdiModuleProps) {
  const { currentUser, dataVersion, broadcastDataChange, notify } = useAppShared();

  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [summary, setSummary] = useState<SunatSummary>({
    pending: 0,
    sent: 0,
    accepted: 0,
    observed: 0,
    rejected: 0,
    total: 0,
    workerEnabled: true,
    maxRetries: 5,
  });
  const [submissions, setSubmissions] = useState<SunatSubmissionRow[]>([]);
  const [statusFilter, setStatusFilter] = useState<string>('ALL');
  const [kindFilter, setKindFilter] = useState<string>('ALL');
  const [summaryDate, setSummaryDate] = useState<string>(() =>
    new Date().toISOString().slice(0, 10),
  );
  const [busyAction, setBusyAction] = useState<boolean>(false);

  const [xmlModalData, setXmlModalData] = useState<{
    submissionId: number;
    xmlFilename: string;
    xmlHash: string;
    status: string;
    cdrCode: string | null;
    cdrDescription: string | null;
    xmlContent: string;
  } | null>(null);
  const [ticketSaleId, setTicketSaleId] = useState<number | null>(null);

  const loadData = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const qs = new URLSearchParams();
      if (statusFilter !== 'ALL') qs.set('status', statusFilter);
      if (kindFilter !== 'ALL') qs.set('kind', kindFilter);

      const [sumRes, listRes] = await Promise.all([
        fetch('/api/sunat/summary'),
        fetch(`/api/sunat/submissions${qs.toString() ? `?${qs.toString()}` : ''}`),
      ]);
      if (!sumRes.ok || !listRes.ok) {
        throw new Error('No se pudo consultar la bandeja de envíos SUNAT.');
      }
      setSummary(await sumRes.json());
      setSubmissions(await listRes.json());
    } catch (e: any) {
      setError(e.message || 'Error cargando bandeja SUNAT');
    } finally {
      setLoading(false);
    }
  }, [statusFilter, kindFilter]);

  useEffect(() => {
    loadData();
  }, [loadData, dataVersion]);

  // Refresco suave mientras el módulo esté visible para observar avance del worker cada 15s
  useEffect(() => {
    if (!isVisible) return;
    const timer = setInterval(() => {
      loadData();
    }, 15000);
    return () => clearInterval(timer);
  }, [isVisible, loadData]);

  const handleProcessPending = async () => {
    setBusyAction(true);
    try {
      const res = await fetch('/api/sunat/process-pending', { method: 'POST' });
      const data = await res.json();
      if (!res.ok) {
        notify('err', data.message || 'Error al procesar cola SUNAT.');
        return;
      }
      notify(
        'ok',
        `Cola procesada: ${data.processedCount} envío(s) — ${data.acceptedCount} aceptado(s), ${data.observedCount} observado(s), ${data.rejectedCount} rechazado(s).`,
      );
      broadcastDataChange();
    } finally {
      setBusyAction(false);
    }
  };

  const handleSendOne = async (id: number) => {
    setBusyAction(true);
    try {
      const res = await fetch(`/api/sunat/submissions/${id}/send`, { method: 'POST' });
      const data = await res.json();
      if (!res.ok) {
        notify('err', data.message || 'No se pudo enviar el comprobante.');
        return;
      }
      notify(
        data.status === 'ACCEPTED' ? 'ok' : 'err',
        `Envío #${id}: ${data.status} (CDR ${data.cdrCode || 'N/A'}) — ${data.cdrDescription || ''}`,
      );
      broadcastDataChange();
    } finally {
      setBusyAction(false);
    }
  };

  const handleGenerateDailySummary = async () => {
    setBusyAction(true);
    try {
      const res = await fetch('/api/sunat/daily-summary', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ date: summaryDate, branchId: currentUser?.branchId ?? 1 }),
      });
      const data = await res.json();
      if (!res.ok) {
        notify('err', data.message || 'No se pudo generar el Resumen Diario.');
        return;
      }
      notify(
        'ok',
        `Resumen Diario ${data.xmlFilename} generado con ${data.boletaCount} boleta(s).`,
      );
      broadcastDataChange();
    } finally {
      setBusyAction(false);
    }
  };

  const handleViewXml = async (id: number) => {
    const res = await fetch(`/api/sunat/submissions/${id}/xml`);
    const data = await res.json();
    if (!res.ok) {
      notify('err', data.message || 'No se pudo generar vista previa XML.');
      return;
    }
    setXmlModalData(data);
  };

  const handleDownloadXml = () => {
    if (!xmlModalData) return;
    const blob = new Blob([xmlModalData.xmlContent], { type: 'application/xml;charset=utf-8' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = xmlModalData.xmlFilename || `sunat-${xmlModalData.submissionId}.xml`;
    a.click();
    URL.revokeObjectURL(url);
  };

  const kpiCards = [
    {
      key: 'ALL',
      label: 'Todos los Envíos',
      count: summary.total,
      icon: FileCheck2,
      activeBorder: 'border-brand-600 bg-brand-50/70 dark:bg-brand-950/50',
      textColor: 'text-brand-800 dark:text-brand-200',
    },
    {
      key: 'PENDING',
      label: 'En Cola (PENDING)',
      count: summary.pending + summary.sent,
      icon: Clock,
      activeBorder: 'border-slate-500 bg-slate-100 dark:bg-slate-800',
      textColor: 'text-slate-800 dark:text-slate-200',
    },
    {
      key: 'ACCEPTED',
      label: 'Aceptados CDR',
      count: summary.accepted,
      icon: CheckCircle2,
      activeBorder: 'border-emerald-600 bg-emerald-50/70 dark:bg-emerald-950/50',
      textColor: 'text-emerald-800 dark:text-emerald-200',
    },
    {
      key: 'OBSERVED',
      label: 'Observados',
      count: summary.observed,
      icon: AlertTriangle,
      activeBorder: 'border-amber-600 bg-amber-50/70 dark:bg-amber-950/50',
      textColor: 'text-amber-800 dark:text-amber-200',
    },
    {
      key: 'REJECTED',
      label: 'Bandeja Rechazos',
      count: summary.rejected,
      icon: XCircle,
      activeBorder: 'border-red-600 bg-red-50/70 dark:bg-red-950/50',
      textColor: 'text-red-800 dark:text-red-200',
    },
  ];

  return (
    <div className="h-full min-h-0 flex flex-col p-4 gap-3 bg-slate-50 dark:bg-slate-900 overflow-auto">
      {/* Encabezado y Acciones */}
      <div className="bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl p-3 flex flex-wrap items-center justify-between gap-3">
        <div>
          <h2 className="text-base font-extrabold text-slate-900 dark:text-white flex items-center gap-2">
            <FileCheck2 className="w-5 h-5 text-brand-700 dark:text-brand-400" />
            Facturación Electrónica SUNAT / OSE (Outbox Asíncrono UBL 2.1)
          </h2>
          <p className="text-xs text-slate-500 dark:text-slate-400 mt-0.5 flex items-center gap-1.5">
            <Info className="w-3.5 h-3.5 text-brand-600 shrink-0" />
            Worker automático cada 15s (máx. {summary.maxRetries} reintentos con backoff). Las{' '}
            <span className="font-mono font-semibold">NOTA_VENTA</span> internas nunca entran a SUNAT.
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          <div className="flex items-center gap-1.5 bg-slate-50 dark:bg-slate-900 border border-slate-200 dark:border-slate-700 rounded-lg px-2 py-1">
            <input
              type="date"
              value={summaryDate}
              onChange={(e) => setSummaryDate(e.target.value)}
              aria-label="Fecha para Resumen Diario de Boletas"
              className="bg-transparent text-xs text-slate-800 dark:text-slate-200 focus:outline-none"
            />
            <button
              type="button"
              disabled={busyAction}
              onClick={handleGenerateDailySummary}
              className="px-2.5 py-1 rounded bg-white hover:bg-slate-100 dark:bg-slate-800 dark:hover:bg-slate-700 border border-slate-300 dark:border-slate-600 text-xs font-semibold text-slate-800 dark:text-slate-100 flex items-center gap-1"
            >
              <FileSpreadsheet className="w-3.5 h-3.5 text-brand-700" /> Resumen Diario Boletas
            </button>
          </div>

          <button
            type="button"
            disabled={busyAction}
            onClick={handleProcessPending}
            className="px-3 py-2 rounded-lg bg-brand-700 hover:bg-brand-800 text-white text-xs font-bold flex items-center gap-1.5 shadow-sm"
          >
            <Play className="w-3.5 h-3.5" /> Procesar Cola Ahora
          </button>

          <button
            type="button"
            onClick={loadData}
            className="px-2.5 py-2 rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 hover:bg-slate-50 text-xs font-semibold text-slate-700 dark:text-slate-200 flex items-center gap-1"
          >
            <RefreshCw className="w-3.5 h-3.5" /> Actualizar
          </button>
        </div>
      </div>

      {/* KPIs clickeables + Filtro de Tipo */}
      <div className="grid grid-cols-2 sm:grid-cols-5 gap-2.5">
        {kpiCards.map((k) => {
          const Icon = k.icon;
          const active = statusFilter === k.key;
          return (
            <button
              key={k.key}
              type="button"
              onClick={() => setStatusFilter(k.key)}
              className={`p-3 rounded-xl border text-left transition-colors ${
                active
                  ? k.activeBorder
                  : 'bg-white dark:bg-slate-800 border-slate-200 dark:border-slate-700 hover:bg-slate-50 dark:hover:bg-slate-700/60'
              }`}
            >
              <div className={`text-[11px] font-bold flex items-center gap-1.5 ${k.textColor}`}>
                <Icon className="w-3.5 h-3.5 shrink-0" />
                {k.label}
              </div>
              <div className="text-2xl font-extrabold text-slate-900 dark:text-white tabular-nums mt-1">
                {k.count}
              </div>
            </button>
          );
        })}
      </div>

      {/* Tabla principal de envíos SUNAT */}
      <div className="flex-1 min-h-0 bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl flex flex-col overflow-hidden">
        <div className="px-3.5 py-2.5 border-b border-slate-200 dark:border-slate-700 flex flex-wrap items-center justify-between gap-2 bg-slate-50/70 dark:bg-slate-800">
          <div className="text-xs font-bold text-slate-800 dark:text-slate-200">
            Registro de Envíos UBL 2.1 ({submissions.length})
          </div>
          <div className="flex items-center gap-1.5 text-xs">
            <span className="text-slate-500">Tipo:</span>
            {(['ALL', 'DOCUMENT', 'DAILY_SUMMARY', 'VOID_COMMUNICATION'] as const).map((t) => (
              <button
                key={t}
                type="button"
                onClick={() => setKindFilter(t)}
                className={`px-2 py-1 rounded-md font-semibold border ${
                  kindFilter === t
                    ? 'bg-brand-700 text-white border-brand-700'
                    : 'bg-white dark:bg-slate-900 text-slate-600 dark:text-slate-300 border-slate-300 dark:border-slate-700'
                }`}
              >
                {t === 'ALL' ? 'Todos' : kindLabel(t)}
              </button>
            ))}
          </div>
        </div>

        <div className="flex-1 overflow-auto">
          {loading ? (
            <div className="p-4">
              <SkeletonRows rows={6} />
            </div>
          ) : error ? (
            <div className="p-4">
              <ErrorState message={error} onRetry={loadData} />
            </div>
          ) : submissions.length === 0 ? (
            <div className="py-12 text-center text-xs text-slate-500 dark:text-slate-400">
              No hay envíos SUNAT para los filtros seleccionados. Emita una Boleta, Factura o Nota de Crédito desde el POS.
            </div>
          ) : (
            <table className="w-full text-xs text-left border-collapse">
              <thead className="sticky top-0 bg-slate-100 dark:bg-slate-900 text-slate-600 dark:text-slate-300 border-b border-slate-200 dark:border-slate-700">
                <tr>
                  <th className="py-2 px-3 font-bold">#ID / Fecha</th>
                  <th className="py-2 px-3 font-bold">Tipo Envío</th>
                  <th className="py-2 px-3 font-bold">Comprobante(s) / Cliente</th>
                  <th className="py-2 px-3 font-bold text-right">Importe</th>
                  <th className="py-2 px-3 font-bold">XML & Hash SHA-256</th>
                  <th className="py-2 px-3 font-bold">Estado CDR</th>
                  <th className="py-2 px-3 font-bold text-center">Reintentos</th>
                  <th className="py-2 px-3 font-bold text-right">Acciones</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100 dark:divide-slate-700">
                {submissions.map((s) => (
                  <tr
                    key={s.id}
                    className="hover:bg-slate-50 dark:hover:bg-slate-700/40 transition-colors"
                  >
                    <td className="py-2.5 px-3 whitespace-nowrap">
                      <div className="font-mono font-bold text-slate-900 dark:text-white">
                        #{s.id}
                      </div>
                      <div className="text-[11px] text-slate-500 tabular-nums">
                        {formatDatePE(s.reference_date)}
                      </div>
                    </td>
                    <td className="py-2.5 px-3 whitespace-nowrap">
                      <span className="px-2 py-0.5 rounded bg-slate-100 dark:bg-slate-900 border border-slate-200 dark:border-slate-700 font-semibold text-slate-800 dark:text-slate-200">
                        {kindLabel(s.kind)}
                      </span>
                    </td>
                    <td className="py-2.5 px-3 max-w-[260px]">
                      <div className="font-mono font-bold text-slate-900 dark:text-white truncate">
                        {s.documents_summary || 'Sin comprobantes'}
                      </div>
                      <div className="text-[11px] text-slate-500 dark:text-slate-400 truncate">
                        {s.customer_summary || '—'}
                      </div>
                    </td>
                    <td className="py-2.5 px-3 text-right font-bold tabular-nums whitespace-nowrap text-slate-900 dark:text-white">
                      {formatPEN(s.total_amount)}
                    </td>
                    <td className="py-2.5 px-3 max-w-[240px]">
                      <div className="font-mono text-[11px] text-slate-800 dark:text-slate-200 truncate">
                        {s.xml_filename}
                      </div>
                      <div className="font-mono text-[10px] text-slate-500 truncate">
                        {s.xml_hash ? `Digest: ${s.xml_hash}` : 'Sin firma aún'}
                      </div>
                    </td>
                    <td className="py-2.5 px-3 max-w-[260px]">
                      <SunatStatusBadge status={s.status} cdrCode={s.cdr_code} />
                      {s.cdr_description && (
                        <div
                          title={s.cdr_description}
                          className="text-[10px] text-slate-500 dark:text-slate-400 truncate mt-0.5"
                        >
                          {s.cdr_description}
                        </div>
                      )}
                    </td>
                    <td className="py-2.5 px-3 text-center font-mono tabular-nums text-slate-700 dark:text-slate-300">
                      {s.retry_count}
                    </td>
                    <td className="py-2.5 px-3 text-right whitespace-nowrap">
                      <div className="inline-flex items-center gap-1">
                        {s.status !== 'ACCEPTED' && (
                          <button
                            type="button"
                            disabled={busyAction}
                            onClick={() => handleSendOne(s.id)}
                            className="px-2 py-1 rounded bg-brand-700 hover:bg-brand-800 text-white text-[11px] font-bold inline-flex items-center gap-1"
                          >
                            <Send className="w-3 h-3" /> Enviar
                          </button>
                        )}
                        <button
                          type="button"
                          onClick={() => handleViewXml(s.id)}
                          className="px-2 py-1 rounded border border-slate-300 dark:border-slate-600 bg-white dark:bg-slate-900 hover:bg-slate-100 text-slate-700 dark:text-slate-200 text-[11px] font-semibold inline-flex items-center gap-1"
                        >
                          <Code2 className="w-3 h-3" /> XML
                        </button>
                        {s.primary_sale_id && (
                          <button
                            type="button"
                            onClick={() => setTicketSaleId(s.primary_sale_id)}
                            className="px-2 py-1 rounded border border-slate-300 dark:border-slate-600 bg-white dark:bg-slate-900 hover:bg-slate-100 text-slate-700 dark:text-slate-200 text-[11px] font-semibold inline-flex items-center gap-1"
                          >
                            <Printer className="w-3 h-3" /> Ticket
                          </button>
                        )}
                      </div>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </div>
      </div>

      {/* Modal Visor XML UBL 2.1 */}
      <Modal
        open={Boolean(xmlModalData)}
        title={`Visor XML UBL 2.1 — ${xmlModalData?.xmlFilename || ''}`}
        subtitle={
          xmlModalData
            ? `Hash SHA-256: ${xmlModalData.xmlHash || 'N/A'} · Estado: ${xmlModalData.status}`
            : ''
        }
        onClose={() => setXmlModalData(null)}
        maxWidth="max-w-3xl"
      >
        {xmlModalData && (
          <div className="space-y-3 text-xs">
            <pre className="max-h-[55vh] overflow-auto p-3 rounded-lg bg-slate-950 text-emerald-300 font-mono text-[11px] leading-relaxed border border-slate-800">
              {xmlModalData.xmlContent}
            </pre>
            <div className="flex justify-end gap-2 pt-2 border-t border-slate-200 dark:border-slate-700">
              <button
                type="button"
                onClick={async () => {
                  await navigator.clipboard.writeText(xmlModalData.xmlContent);
                  notify('ok', 'XML UBL 2.1 copiado al portapapeles.');
                }}
                className="px-3 py-1.5 rounded-lg border border-slate-300 dark:border-slate-700 text-slate-700 dark:text-slate-200 font-semibold flex items-center gap-1.5"
              >
                <Copy className="w-3.5 h-3.5" /> Copiar XML
              </button>
              <button
                type="button"
                onClick={handleDownloadXml}
                className="px-3.5 py-1.5 rounded-lg bg-brand-700 hover:bg-brand-800 text-white font-bold flex items-center gap-1.5"
              >
                <Download className="w-3.5 h-3.5" /> Descargar .XML
              </button>
            </div>
          </div>
        )}
      </Modal>

      {/* Modal Ticket 80 mm */}
      <ThermalTicket80mmModal saleId={ticketSaleId} onClose={() => setTicketSaleId(null)} />
    </div>
  );
}
