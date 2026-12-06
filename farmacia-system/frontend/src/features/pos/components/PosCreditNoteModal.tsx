import React from 'react';
import { Lock } from 'lucide-react';
import { formatPEN, Modal } from '../../../components/ui/DesignSystem';

interface Props {
  sale: any | null;
  reasonCode: string;
  onReasonCodeChange: (code: string) => void;
  reasonText: string;
  onReasonTextChange: (text: string) => void;
  supervisorUsername?: string;
  onSupervisorUsernameChange?: (username: string) => void;
  supervisorPin: string;
  onSupervisorPinChange: (pin: string) => void;
  onClose: () => void;
  onSubmit: (e: React.FormEvent) => void;
}

export default function PosCreditNoteModal({
  sale,
  reasonCode,
  onReasonCodeChange,
  reasonText,
  onReasonTextChange,
  supervisorUsername = '',
  onSupervisorUsernameChange,
  supervisorPin,
  onSupervisorPinChange,
  onClose,
  onSubmit,
}: Props) {
  return (
    <Modal
      open={Boolean(sale)}
      title="Confirmar Emisión de Nota de Crédito y Reversión de Lotes"
      subtitle={
        sale
          ? `Comprobante original: ${sale.doc_type} ${sale.full_document} (${formatPEN(sale.total)})`
          : ''
      }
      onClose={onClose}
    >
      <form onSubmit={onSubmit} className="space-y-3 text-xs">
        <div className="p-2.5 rounded-lg bg-red-50 dark:bg-red-950/60 border border-red-300 dark:border-red-800 text-red-900 dark:text-red-200">
          <div className="font-bold">Se revertirán los siguientes lotes al almacén:</div>
          <div className="font-mono mt-1">{sale?.lots_consumed_summary || 'Lotes asociados'}</div>
        </div>

        <div>
          <label className="text-slate-700 dark:text-slate-300 font-bold block mb-1">
            Tipo de Nota de Crédito (Catálogo SUNAT 09) *
          </label>
          <select
            value={reasonCode}
            onChange={(e) => onReasonCodeChange(e.target.value)}
            className="w-full bg-slate-50 dark:bg-slate-900 border border-slate-300 dark:border-slate-700 rounded-lg px-3 py-2 text-slate-900 dark:text-white mb-2"
          >
            <option value="01">01 — Anulación de la operación</option>
            <option value="06">06 — Devolución total</option>
            <option value="07">07 — Devolución por ítem</option>
          </select>
          <label className="text-slate-700 dark:text-slate-300 font-bold block mb-1">
            Descripción del Motivo *
          </label>
          <input
            type="text"
            required
            value={reasonText}
            onChange={(e) => onReasonTextChange(e.target.value)}
            className="w-full bg-slate-50 dark:bg-slate-900 border border-slate-300 dark:border-slate-700 rounded-lg px-3 py-2 text-slate-900 dark:text-white"
          />
        </div>

        {onSupervisorUsernameChange && (
          <div>
            <label className="text-slate-700 dark:text-slate-300 font-bold block mb-1">
              Usuario Supervisor (opcional)
            </label>
            <input
              type="text"
              value={supervisorUsername}
              onChange={(e) => onSupervisorUsernameChange(e.target.value)}
              placeholder="Ej. qf o admin"
              className="w-full bg-slate-50 dark:bg-slate-900 border border-slate-300 dark:border-slate-700 rounded-lg px-3 py-2 text-slate-900 dark:text-white"
            />
          </div>
        )}

        <div>
          <label className="text-slate-700 dark:text-slate-300 font-bold flex items-center gap-1 mb-1">
            <Lock className="w-3.5 h-3.5 text-brand-600" />
            PIN de Autorización de Supervisor / Q.F. *
          </label>
          <input
            type="password"
            required
            autoFocus
            value={supervisorPin}
            onChange={(e) => onSupervisorPinChange(e.target.value)}
            placeholder="PIN de supervisor"
            className="w-full bg-slate-50 dark:bg-slate-900 border border-slate-300 dark:border-slate-700 rounded-lg px-3 py-2 text-slate-900 dark:text-white font-mono"
          />
        </div>

        <div className="flex justify-end gap-2 pt-2 border-t border-slate-200 dark:border-slate-700">
          <button
            type="button"
            onClick={onClose}
            className="px-3 py-2 rounded-lg border border-slate-300 dark:border-slate-700 text-slate-700 dark:text-slate-300 font-semibold"
          >
            Cancelar
          </button>
          <button
            type="submit"
            className="px-4 py-2 rounded-lg bg-red-600 hover:bg-red-700 text-white font-bold shadow-sm"
          >
            Autorizar Nota de Crédito y Revertir Lotes
          </button>
        </div>
      </form>
    </Modal>
  );
}
