import React from 'react';
import { AlertTriangle } from 'lucide-react';
import { Modal } from '../../components/ui/DesignSystem';
import { useWindowManager } from './WindowManagerContext';

export default function UnsavedChangesModal() {
  const { pendingCloseWindow, cancelCloseWindow, forceCloseWindow } = useWindowManager();

  return (
    <Modal
      open={Boolean(pendingCloseWindow)}
      title="¿Cerrar ventana con cambios sin guardar?"
      subtitle={pendingCloseWindow ? `Ventana: ${pendingCloseWindow.title}` : ''}
      onClose={cancelCloseWindow}
      maxWidth="max-w-md"
    >
      <div className="space-y-4 text-xs">
        <div className="p-3 rounded-lg bg-amber-50 dark:bg-amber-950/60 border border-amber-300 dark:border-amber-700 flex items-start gap-2.5 text-amber-900 dark:text-amber-200">
          <AlertTriangle className="w-4 h-4 text-amber-600 dark:text-amber-400 shrink-0 mt-0.5" />
          <div className="space-y-1">
            <p className="font-bold">Se perderán los datos en memoria si cierra esta ventana.</p>
            <p className="text-amber-800 dark:text-amber-300">
              {pendingCloseWindow?.dirtyMessage ||
                'Existen datos ingresados o pendientes de guardar.'}
            </p>
          </div>
        </div>

        <div className="flex justify-end gap-2 pt-2 border-t border-slate-200 dark:border-slate-700">
          <button
            type="button"
            autoFocus
            onClick={cancelCloseWindow}
            className="px-3.5 py-2 rounded-lg border border-slate-300 dark:border-slate-600 bg-white dark:bg-slate-800 text-slate-800 dark:text-slate-100 font-bold hover:bg-slate-50"
          >
            Seguir editando
          </button>
          <button
            type="button"
            onClick={() => pendingCloseWindow && forceCloseWindow(pendingCloseWindow.id)}
            className="px-3.5 py-2 rounded-lg bg-red-600 hover:bg-red-700 text-white font-bold shadow-sm"
          >
            Descartar y cerrar
          </button>
        </div>
      </div>
    </Modal>
  );
}
