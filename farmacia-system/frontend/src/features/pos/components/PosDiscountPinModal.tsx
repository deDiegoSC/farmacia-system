import React from 'react';
import { Lock } from 'lucide-react';
import { Modal } from '../../../components/ui/DesignSystem';

interface Props {
  open: boolean;
  supervisorUsername?: string;
  onSupervisorUsernameChange?: (username: string) => void;
  pin: string;
  onPinChange: (pin: string) => void;
  onClose: () => void;
  onSubmit: (e: React.FormEvent) => void;
}

export default function PosDiscountPinModal({
  open,
  supervisorUsername = '',
  onSupervisorUsernameChange,
  pin,
  onPinChange,
  onClose,
  onSubmit,
}: Props) {
  return (
    <Modal
      open={open}
      onClose={onClose}
      title="Autorización de Descuento Excesivo"
      subtitle="Uno o más ítems superan el porcentaje máximo permitido"
      maxWidth="max-w-sm"
    >
      <form onSubmit={onSubmit} className="space-y-3 text-xs">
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
            <Lock className="w-3.5 h-3.5 text-amber-600" />
            PIN de Supervisor / Q.F. *
          </label>
          <input
            type="password"
            required
            autoFocus
            value={pin}
            onChange={(e) => onPinChange(e.target.value)}
            placeholder="PIN de supervisor"
            className="w-full bg-slate-50 dark:bg-slate-900 border border-slate-300 dark:border-slate-700 rounded-lg px-3 py-2 text-slate-900 dark:text-white font-mono"
          />
        </div>
        <div className="flex justify-end gap-2 pt-2 border-t border-slate-200 dark:border-slate-700">
          <button
            type="button"
            onClick={onClose}
            className="px-3 py-1.5 rounded-lg border border-slate-300 font-semibold"
          >
            Cancelar
          </button>
          <button
            type="submit"
            className="px-4 py-1.5 rounded-lg bg-amber-600 hover:bg-amber-700 text-white font-bold"
          >
            Autorizar y Cobrar
          </button>
        </div>
      </form>
    </Modal>
  );
}
