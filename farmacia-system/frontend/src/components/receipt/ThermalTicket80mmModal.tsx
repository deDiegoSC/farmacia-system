import React, { useEffect, useMemo, useState } from 'react';
import qrcode from 'qrcode-generator';
import {
  CheckCircle2,
  Clock,
  Copy,
  Printer,
  Send,
  XCircle,
  AlertTriangle,
} from 'lucide-react';
import {
  ErrorState,
  formatDatePE,
  formatPEN,
  Modal,
  SkeletonRows,
} from '../ui/DesignSystem';
import { useAppShared } from '../../core/context/AppSharedContext';

interface TicketLot {
  lotCode: string;
  expirationDate: string;
  quantityBase: number;
}

interface TicketItem {
  id: number;
  sku: string;
  productName: string;
  unitLabel: string;
  quantityDisplay: number;
  quantityBase: number;
  unitPriceInclIgv: number;
  discountAmount: number;
  lineTotal: number;
  lots: TicketLot[];
}

interface TicketPayload {
  saleId: number;
  docType: string;
  series: string;
  number: number;
  fullDocument: string;
  status: string;
  createdAt: string;
  cashierName: string;
  sellerName: string;
  branch: { ruc: string; name: string; address: string; phone: string };
  warehouse: { code: string; name: string };
  customer: { docType: string; docNumber: string; fullName: string; address: string };
  items: TicketItem[];
  totals: {
    taxableAmount: number;
    exemptAmount: number;
    unaffectedAmount: number;
    igvAmount: number;
    discountTotal: number;
    total: number;
  };
  payments: Array<{
    paymentMethod: string;
    amount: number;
    cashReceived: number | null;
    cashChange: number | null;
    referenceCode: string | null;
  }>;
  sunat: {
    applicable: boolean;
    status?: string;
    xmlFilename?: string;
    xmlHash?: string | null;
    ticket?: string | null;
    cdrCode?: string | null;
    cdrDescription?: string | null;
    qrPayload?: string;
  };
}

function docTitle(docType: string): string {
  switch (docType) {
    case 'FACTURA':
      return 'FACTURA ELECTRÓNICA';
    case 'BOLETA':
      return 'BOLETA DE VENTA ELECTRÓNICA';
    case 'NOTA_CREDITO':
      return 'NOTA DE CRÉDITO ELECTRÓNICA';
    case 'NOTA_VENTA':
      return 'NOTA DE VENTA INTERNA';
    default:
      return docType;
  }
}

function paymentMethodLabel(method?: string): string {
  switch ((method || '').toUpperCase()) {
    case 'CASH':
      return 'EFECTIVO';
    case 'YAPE':
      return 'YAPE';
    case 'PLIN':
      return 'PLIN';
    case 'CARD_POS':
      return 'TARJETA';
    case 'TRANSFER':
      return 'TRANSFERENCIA';
    case 'CREDIT':
      return 'CRÉDITO';
    default:
      return method ? method.toUpperCase() : 'EFECTIVO';
  }
}

function formatDateTimePE(iso: string | undefined): string {
  if (!iso) return '—';
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return formatDatePE(iso);
  const dd = String(d.getDate()).padStart(2, '0');
  const mm = String(d.getMonth() + 1).padStart(2, '0');
  const yyyy = d.getFullYear();
  const hh = String(d.getHours()).padStart(2, '0');
  const mi = String(d.getMinutes()).padStart(2, '0');
  return `${dd}/${mm}/${yyyy} ${hh}:${mi}`;
}

/**
 * Matriz QR estándar ISO/IEC 18004 generada con qrcode-generator,
 * 100% escaneable por lectores móviles y validadores SUNAT.
 */
function buildRealQrMatrix(payload: string): boolean[][] {
  const qr = qrcode(0, 'M');
  qr.addData(payload);
  qr.make();
  const count = qr.getModuleCount();
  const grid: boolean[][] = [];
  for (let r = 0; r < count; r++) {
    const row: boolean[] = [];
    for (let c = 0; c < count; c++) {
      row.push(qr.isDark(r, c));
    }
    grid.push(row);
  }
  return grid;
}

export default function ThermalTicket80mmModal({
  saleId,
  onClose,
}: {
  saleId: number | null;
  onClose: () => void;
}) {
  const { notify } = useAppShared();
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [ticket, setTicket] = useState<TicketPayload | null>(null);
  const [sendingBridge, setSendingBridge] = useState(false);

  const loadTicket = async (id: number) => {
    setLoading(true);
    setError(null);
    try {
      const res = await fetch(`/api/sales/${id}/ticket`);
      const data = await res.json();
      if (!res.ok) {
        setError(data.message || 'No se pudo cargar el ticket térmico.');
        return;
      }
      setTicket(data);
    } catch {
      setError('Error de red al obtener los datos del comprobante.');
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    if (saleId != null) {
      loadTicket(saleId);
    } else {
      setTicket(null);
      setError(null);
    }
  }, [saleId]);

  const qrMatrix = useMemo(() => {
    if (!ticket?.sunat?.applicable || !ticket.sunat.qrPayload) return null;
    return buildRealQrMatrix(ticket.sunat.qrPayload);
  }, [ticket]);

  const handlePrintBrowser = () => {
    window.print();
  };

  const handleSendToEscPosAgent = async () => {
    if (!ticket) return;
    setSendingBridge(true);
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), 2000);
    try {
      const res = await fetch('http://localhost:9100/print/escpos', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(ticket),
        signal: controller.signal,
      });
      if (res.ok) {
        notify('ok', `Ticket ${ticket.fullDocument} enviado a impresora térmica ESC/POS.`);
      } else {
        notify('err', 'El agente local ESC/POS rechazó el trabajo de impresión.');
      }
    } catch {
      notify(
        'err',
        'Agente ESC/POS local (localhost:9100) no detectado. Use "Imprimir 80 mm" del navegador.',
      );
    } finally {
      clearTimeout(timer);
      setSendingBridge(false);
    }
  };

  const handleCopyQrOrSummary = async () => {
    if (!ticket) return;
    const text = ticket.sunat.applicable
      ? ticket.sunat.qrPayload || ticket.fullDocument
      : `${ticket.fullDocument} | Total ${formatPEN(ticket.totals.total)}`;
    try {
      await navigator.clipboard.writeText(text);
      notify('ok', 'Cadena SUNAT / resumen copiado al portapapeles.');
    } catch {
      notify('err', 'No se pudo acceder al portapapeles.');
    }
  };

  return (
    <Modal
      open={saleId !== null}
      title="Vista Previa — Ticket Térmico 80 mm"
      subtitle={ticket ? `${docTitle(ticket.docType)} · ${ticket.fullDocument}` : 'Cargando comprobante...'}
      onClose={onClose}
      maxWidth="max-w-md"
    >
      {loading && <SkeletonRows rows={6} />}
      {!loading && error && (
        <ErrorState message={error} onRetry={() => saleId != null && loadTicket(saleId)} />
      )}

      {!loading && !error && ticket && (
        <div className="space-y-3">
          <div className="max-h-[65vh] overflow-y-auto py-1 bg-slate-100 dark:bg-slate-950 rounded-lg border border-slate-200 dark:border-slate-800">
            <div className="thermal-ticket-print-area w-[302px] mx-auto bg-white text-slate-950 font-mono text-[11px] leading-snug p-4 border border-dashed border-slate-300 shadow-sm">
              {/* Cabecera Botica */}
              <div className="text-center border-b border-dashed border-slate-400 pb-2 mb-2">
                <div className="font-bold text-xs uppercase tracking-tight">{ticket.branch.name}</div>
                <div className="font-semibold">RUC: {ticket.branch.ruc}</div>
                {ticket.branch.address && (
                  <div className="text-[10px] text-slate-700">{ticket.branch.address}</div>
                )}
                {ticket.branch.phone && (
                  <div className="text-[10px] text-slate-700">Tel: {ticket.branch.phone}</div>
                )}
              </div>

              {/* Tipo y Serie */}
              <div className="text-center border-b border-dashed border-slate-400 pb-2 mb-2">
                <div className="font-bold text-[11px]">{docTitle(ticket.docType)}</div>
                <div className="font-extrabold text-sm tracking-wide tabular-nums">
                  {ticket.fullDocument}
                </div>
                {ticket.status === 'CREDITED' && (
                  <div className="mt-1 inline-block px-1.5 py-0.5 border border-black font-bold text-[10px]">
                    *** ANULADO CON NOTA DE CRÉDITO ***
                  </div>
                )}
              </div>

              {/* Metadatos y Cliente */}
              <div className="text-[10px] space-y-0.5 border-b border-dashed border-slate-400 pb-2 mb-2">
                <div className="flex justify-between">
                  <span>Fecha:</span>
                  <span className="tabular-nums">{formatDateTimePE(ticket.createdAt)}</span>
                </div>
                <div className="flex justify-between gap-2">
                  <span className="shrink-0">Almacén:</span>
                  <span className="text-right">
                    {ticket.warehouse.code} · {ticket.warehouse.name}
                  </span>
                </div>
                <div className="flex justify-between">
                  <span>Cajero:</span>
                  <span className="truncate max-w-[180px]">{ticket.cashierName}</span>
                </div>
                <div className="pt-1 border-t border-dotted border-slate-300 mt-1">
                  <div>
                    <span className="font-bold">Cliente:</span> {ticket.customer.fullName}
                  </div>
                  <div>
                    <span className="font-bold">Doc:</span> {ticket.customer.docNumber}
                  </div>
                  {ticket.customer.address && (
                    <div className="truncate">Dir: {ticket.customer.address}</div>
                  )}
                </div>
              </div>

              {/* Detalle de Items + Lotes FEFO */}
              <div className="border-b border-dashed border-slate-400 pb-2 mb-2">
                <div className="grid grid-cols-12 font-bold text-[10px] border-b border-slate-400 pb-1 mb-1">
                  <span className="col-span-2">CANT</span>
                  <span className="col-span-5">DESCRIPCIÓN</span>
                  <span className="col-span-2 text-right">P.U.</span>
                  <span className="col-span-3 text-right">IMP.</span>
                </div>
                <div className="space-y-1.5">
                  {ticket.items.map((it) => (
                    <div key={it.id} className="text-[10px]">
                      <div className="grid grid-cols-12 items-start">
                        <span className="col-span-2 tabular-nums">
                          {it.quantityDisplay} {it.unitLabel}
                        </span>
                        <span className="col-span-5 font-semibold pr-1 break-words">
                          {it.productName}
                        </span>
                        <span className="col-span-2 text-right tabular-nums">
                          {Number(it.unitPriceInclIgv).toFixed(2)}
                        </span>
                        <span className="col-span-3 text-right font-bold tabular-nums">
                          {Number(it.lineTotal).toFixed(2)}
                        </span>
                      </div>
                      {it.lots && it.lots.length > 0 && (
                        <div className="pl-2 text-[9px] text-slate-700">
                          {it.lots.map((l, idx) => (
                            <div key={idx} className="tabular-nums">
                              ↳ Lote {l.lotCode} · Vto {formatDatePE(l.expirationDate)} ({l.quantityBase}u)
                            </div>
                          ))}
                        </div>
                      )}
                    </div>
                  ))}
                </div>
              </div>

              {/* Totales Tributarios */}
              <div className="text-[10px] space-y-0.5 border-b border-dashed border-slate-400 pb-2 mb-2 tabular-nums">
                <div className="flex justify-between">
                  <span>OP. GRAVADA:</span>
                  <span>S/ {Number(ticket.totals.taxableAmount).toFixed(2)}</span>
                </div>
                {Number(ticket.totals.exemptAmount) > 0 && (
                  <div className="flex justify-between">
                    <span>OP. EXONERADA:</span>
                    <span>S/ {Number(ticket.totals.exemptAmount).toFixed(2)}</span>
                  </div>
                )}
                {Number(ticket.totals.unaffectedAmount) > 0 && (
                  <div className="flex justify-between">
                    <span>OP. INAFECTA:</span>
                    <span>S/ {Number(ticket.totals.unaffectedAmount).toFixed(2)}</span>
                  </div>
                )}
                {Number(ticket.totals.discountTotal) > 0 && (
                  <div className="flex justify-between">
                    <span>DESCUENTO:</span>
                    <span>- S/ {Number(ticket.totals.discountTotal).toFixed(2)}</span>
                  </div>
                )}
                <div className="flex justify-between">
                  <span>I.G.V. (18%):</span>
                  <span>S/ {Number(ticket.totals.igvAmount).toFixed(2)}</span>
                </div>
                <div className="flex justify-between text-xs font-extrabold border-t border-slate-400 pt-1 mt-1">
                  <span>TOTAL A PAGAR:</span>
                  <span>{formatPEN(ticket.totals.total)}</span>
                </div>
              </div>

              {/* Pagos */}
              {ticket.payments && ticket.payments.length > 0 && (
                <div className="text-[10px] space-y-0.5 border-b border-dashed border-slate-400 pb-2 mb-2 tabular-nums">
                  {ticket.payments.map((p, idx) => {
                    const method = p.paymentMethod || (p as any).payment_method;
                    const received = p.cashReceived ?? (p as any).cash_received;
                    const change = p.cashChange ?? (p as any).cash_change;
                    const ref = p.referenceCode ?? (p as any).reference_code;
                    return (
                      <div key={idx}>
                        <div className="flex justify-between">
                          <span>PAGO ({paymentMethodLabel(method)}):</span>
                          <span>S/ {Number(p.amount).toFixed(2)}</span>
                        </div>
                        {ref && (
                          <div className="text-[9px] text-slate-700">Ref: {ref}</div>
                        )}
                        {received != null && (
                          <div className="flex justify-between text-[9px] text-slate-700">
                            <span>Recibido: S/ {Number(received).toFixed(2)}</span>
                            <span>Vuelto: S/ {Number(change ?? 0).toFixed(2)}</span>
                          </div>
                        )}
                      </div>
                    );
                  })}
                </div>
              )}

              {/* Bloque SUNAT QR / Nota Interna */}
              {ticket.sunat.applicable ? (
                <div className="text-center space-y-1.5 pt-1">
                  {qrMatrix && (
                    <div className="flex justify-center">
                      <svg
                        width="104"
                        height="104"
                        viewBox={`-2 -2 ${qrMatrix.length + 4} ${qrMatrix.length + 4}`}
                        shapeRendering="crispEdges"
                        aria-label="Código QR SUNAT"
                        className="border border-slate-200 bg-white"
                      >
                        <rect
                          x={-2}
                          y={-2}
                          width={qrMatrix.length + 4}
                          height={qrMatrix.length + 4}
                          fill="#ffffff"
                        />
                        {qrMatrix.map((row, r) =>
                          row.map((cell, c) =>
                            cell ? <rect key={`${r}-${c}`} x={c} y={r} width="1" height="1" fill="#000000" /> : null,
                          ),
                        )}
                      </svg>
                    </div>
                  )}
                  <div className="text-[9px] break-all text-slate-700">
                    Hash: {ticket.sunat.xmlHash || 'Pendiente de firma XML'}
                  </div>
                  <div className="text-[9px] font-semibold">
                    SUNAT/OSE: {ticket.sunat.status}
                    {ticket.sunat.cdrCode ? ` (CDR ${ticket.sunat.cdrCode})` : ''}
                  </div>
                  <div className="text-[9px] text-slate-600">
                    Representación impresa del comprobante electrónico.
                  </div>
                </div>
              ) : (
                <div className="text-center pt-1 text-[9px] font-bold">
                  DOCUMENTO INTERNO DE CONTROL
                  <div className="font-normal text-slate-600">Sin valor tributario ante SUNAT</div>
                </div>
              )}
            </div>
          </div>

          {/* Estado SUNAT resumido en pantalla (no se imprime) */}
          {ticket.sunat.applicable && (
            <div className="no-print px-2.5 py-2 rounded-lg bg-slate-50 dark:bg-slate-800 border border-slate-200 dark:border-slate-700 flex items-center justify-between text-[11px]">
              <span className="text-slate-600 dark:text-slate-300 font-medium">Estado OSE/SUNAT:</span>
              {ticket.sunat.status === 'ACCEPTED' ? (
                <span className="inline-flex items-center gap-1 font-bold text-emerald-700 dark:text-emerald-400">
                  <CheckCircle2 className="w-3.5 h-3.5" /> Aceptado (CDR {ticket.sunat.cdrCode})
                </span>
              ) : ticket.sunat.status === 'REJECTED' ? (
                <span className="inline-flex items-center gap-1 font-bold text-red-700 dark:text-red-400">
                  <XCircle className="w-3.5 h-3.5" /> Rechazado ({ticket.sunat.cdrCode})
                </span>
              ) : ticket.sunat.status === 'OBSERVED' ? (
                <span className="inline-flex items-center gap-1 font-bold text-amber-700 dark:text-amber-400">
                  <AlertTriangle className="w-3.5 h-3.5" /> Observado ({ticket.sunat.cdrCode})
                </span>
              ) : (
                <span className="inline-flex items-center gap-1 font-bold text-brand-700 dark:text-brand-300">
                  <Clock className="w-3.5 h-3.5" /> En cola asíncrona (PENDING)
                </span>
              )}
            </div>
          )}

          {/* Barra de acciones */}
          <div className="no-print flex flex-wrap items-center justify-end gap-2 pt-2 border-t border-slate-200 dark:border-slate-700">
            <button
              type="button"
              onClick={handleCopyQrOrSummary}
              className="px-2.5 py-2 rounded-lg border border-slate-300 dark:border-slate-700 text-slate-700 dark:text-slate-200 hover:bg-slate-50 dark:hover:bg-slate-800 text-xs font-semibold flex items-center gap-1.5"
            >
              <Copy className="w-3.5 h-3.5" /> Copiar QR
            </button>
            <button
              type="button"
              disabled={sendingBridge}
              onClick={handleSendToEscPosAgent}
              className="px-2.5 py-2 rounded-lg border border-slate-300 dark:border-slate-700 text-slate-700 dark:text-slate-200 hover:bg-slate-50 dark:hover:bg-slate-800 text-xs font-semibold flex items-center gap-1.5"
            >
              <Send className="w-3.5 h-3.5" /> Agente ESC/POS
            </button>
            <button
              type="button"
              onClick={handlePrintBrowser}
              className="px-3.5 py-2 rounded-lg bg-brand-700 hover:bg-brand-800 text-white text-xs font-bold flex items-center gap-1.5 shadow-sm"
            >
              <Printer className="w-3.5 h-3.5" /> Imprimir 80 mm
            </button>
          </div>
        </div>
      )}
    </Modal>
  );
}
