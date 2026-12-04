import React, { useEffect } from 'react';
import {
  AlertCircle,
  AlertTriangle,
  CheckCircle2,
  Clock,
  RefreshCw,
  ShieldAlert,
  X,
  XCircle,
  PackageX,
} from 'lucide-react';

const penFormatter = new Intl.NumberFormat('es-PE', {
  minimumFractionDigits: 2,
  maximumFractionDigits: 2,
});

export function formatPEN(amount: number | string | undefined | null): string {
  const num = Number(amount ?? 0);
  if (Number.isNaN(num)) return 'S/ 0.00';
  return `S/ ${penFormatter.format(num)}`;
}

export function formatDatePE(isoDate: string | undefined | null): string {
  if (!isoDate) return '—';
  const clean = isoDate.slice(0, 10);
  const parts = clean.split('-');
  if (parts.length !== 3) return isoDate;
  return `${parts[2]}/${parts[1]}/${parts[0]}`;
}

export function SemaphoreBadge({
  semaphore,
  days,
}: {
  semaphore: string;
  days?: number;
}) {
  const dText = days !== undefined ? ` (${days}d)` : '';
  if (semaphore === 'VENCIDO') {
    return (
      <span className="inline-flex items-center gap-1 px-2 py-0.5 text-[11px] font-bold rounded border bg-red-50 text-red-800 border-red-300 dark:bg-red-950/80 dark:text-red-200 dark:border-red-700 tabular-nums">
        <XCircle className="w-3 h-3 shrink-0" />
        VENCIDO{dText}
      </span>
    );
  }
  if (semaphore === 'ROJO_30') {
    return (
      <span className="inline-flex items-center gap-1 px-2 py-0.5 text-[11px] font-bold rounded border bg-orange-50 text-orange-800 border-orange-300 dark:bg-orange-950/80 dark:text-orange-200 dark:border-orange-700 tabular-nums">
        <AlertTriangle className="w-3 h-3 shrink-0" />
        ≤30 DÍAS{dText}
      </span>
    );
  }
  if (semaphore === 'AMARILLO_90') {
    return (
      <span className="inline-flex items-center gap-1 px-2 py-0.5 text-[11px] font-bold rounded border bg-amber-50 text-amber-800 border-amber-300 dark:bg-amber-950/80 dark:text-amber-200 dark:border-amber-700 tabular-nums">
        <Clock className="w-3 h-3 shrink-0" />
        ≤90 DÍAS{dText}
      </span>
    );
  }
  return (
    <span className="inline-flex items-center gap-1 px-2 py-0.5 text-[11px] font-semibold rounded border bg-emerald-50 text-emerald-800 border-emerald-300 dark:bg-emerald-950/80 dark:text-emerald-200 dark:border-emerald-700 tabular-nums">
      <CheckCircle2 className="w-3 h-3 shrink-0" />
      VIGENTE{dText}
    </span>
  );
}

export function StockBadge({
  stockBase,
  minStock,
  unitCode,
}: {
  stockBase: number;
  minStock: number;
  unitCode: string;
}) {
  if (stockBase <= 0) {
    return (
      <span className="inline-flex items-center gap-1 px-2 py-0.5 rounded text-xs font-bold border bg-red-50 text-red-800 border-red-300 dark:bg-red-950/80 dark:text-red-200 dark:border-red-700 tabular-nums">
        <PackageX className="w-3.5 h-3.5 shrink-0" />
        AGOTADO (0)
      </span>
    );
  }
  if (stockBase <= minStock) {
    return (
      <span
        title={`Stock mínimo configurado: ${minStock} ${unitCode}`}
        className="inline-flex items-center gap-1 px-2 py-0.5 rounded text-xs font-bold border bg-amber-50 text-amber-900 border-amber-300 dark:bg-amber-950/80 dark:text-amber-200 dark:border-amber-700 tabular-nums"
      >
        <AlertTriangle className="w-3.5 h-3.5 shrink-0" />
        {stockBase} {unitCode} (Mín)
      </span>
    );
  }
  return (
    <span className="inline-flex items-center gap-1 px-2 py-0.5 rounded text-xs font-bold border bg-emerald-50 text-emerald-800 border-emerald-200 dark:bg-emerald-950/60 dark:text-emerald-300 dark:border-emerald-800 tabular-nums">
      {stockBase} {unitCode}
    </span>
  );
}

export function PsychotropicBadge() {
  return (
    <span className="inline-flex items-center gap-1 px-1.5 py-0.5 text-[10px] font-bold rounded border bg-violet-50 text-violet-800 border-violet-300 dark:bg-violet-950/90 dark:text-violet-200 dark:border-violet-700">
      <ShieldAlert className="w-3 h-3 shrink-0" />
      PSICOTRÓPICO (RECETA CMP)
    </span>
  );
}

interface ModalProps {
  open: boolean;
  title: string;
  subtitle?: string;
  onClose: () => void;
  children: React.ReactNode;
  maxWidth?: string;
}

export function Modal({
  open,
  title,
  subtitle,
  onClose,
  children,
  maxWidth = 'max-w-lg',
}: ModalProps) {
  useEffect(() => {
    if (!open) return;
    const handleKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        e.stopPropagation();
        onClose();
      }
    };
    window.addEventListener('keydown', handleKey);
    return () => window.removeEventListener('keydown', handleKey);
  }, [open, onClose]);

  if (!open) return null;

  return (
    <div
      role="dialog"
      aria-modal="true"
      className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/60 backdrop-blur-[1px] p-4"
    >
      <div
        className={`w-full ${maxWidth} bg-white dark:bg-slate-900 border border-slate-200 dark:border-slate-700 rounded-xl shadow-xl overflow-hidden`}
      >
        <div className="px-4 py-3 bg-slate-50 dark:bg-slate-800/70 border-b border-slate-200 dark:border-slate-700 flex items-center justify-between">
          <div>
            <h3 className="text-sm font-bold text-slate-900 dark:text-white">{title}</h3>
            {subtitle && (
              <p className="text-xs text-slate-500 dark:text-slate-400 mt-0.5">{subtitle}</p>
            )}
          </div>
          <button
            type="button"
            onClick={onClose}
            aria-label="Cerrar ventana"
            className="p-1 rounded-lg text-slate-500 hover:text-slate-800 hover:bg-slate-200/60 dark:hover:text-white dark:hover:bg-slate-700 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-brand-600"
          >
            <X className="w-4 h-4" />
          </button>
        </div>
        <div className="p-4">{children}</div>
      </div>
    </div>
  );
}

export function SkeletonRows({ cols = 5, rows = 4 }: { cols?: number; rows?: number }) {
  return (
    <>
      {Array.from({ length: rows }).map((_, r) => (
        <tr key={r} className="animate-pulse">
          {Array.from({ length: cols }).map((__, c) => (
            <td key={c} className="py-3 px-2.5">
              <div className="h-4 bg-slate-200 dark:bg-slate-800 rounded w-full" />
            </td>
          ))}
        </tr>
      ))}
    </>
  );
}

export function ErrorState({
  message,
  onRetry,
}: {
  message: string;
  onRetry: () => void;
}) {
  return (
    <div className="p-4 rounded-lg border border-red-200 bg-red-50 dark:bg-red-950/40 dark:border-red-800 flex items-center justify-between gap-3">
      <div className="flex items-center gap-2 text-xs text-red-800 dark:text-red-200 font-medium">
        <AlertCircle className="w-4 h-4 shrink-0 text-red-600 dark:text-red-400" />
        <span>{message}</span>
      </div>
      <button
        type="button"
        onClick={onRetry}
        className="px-3 py-1.5 rounded-md bg-white dark:bg-slate-800 border border-red-300 dark:border-red-700 text-xs font-bold text-red-700 dark:text-red-200 hover:bg-red-100 flex items-center gap-1.5"
      >
        <RefreshCw className="w-3.5 h-3.5" />
        Reintentar
      </button>
    </div>
  );
}
