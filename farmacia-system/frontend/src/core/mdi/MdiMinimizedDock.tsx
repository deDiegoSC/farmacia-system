import React from 'react';
import { Maximize2, X } from 'lucide-react';
import { getModule } from './moduleRegistry';
import { useWindowManager } from './WindowManagerContext';

export default function MdiMinimizedDock() {
  const { windows, focusWindow, requestCloseWindow } = useWindowManager();
  const minimizedWindows = windows.filter((w) => w.isMinimized);

  if (minimizedWindows.length === 0) return null;

  return (
    <footer
      aria-label="Ventanas minimizadas"
      className="shrink-0 bg-[var(--surface-tint)] border-t border-[var(--surface-border)] px-3 py-1.5 flex items-center gap-2 overflow-x-auto"
    >
      <span className="text-[10px] font-bold uppercase text-slate-500 dark:text-slate-400 shrink-0">
        Minimizadas:
      </span>
      {minimizedWindows.map((win) => {
        const mod = getModule(win.moduleId);
        const Icon = mod?.icon;
        return (
          <div
            key={win.id}
            onClick={() => focusWindow(win.id)}
            className="inline-flex items-center gap-1.5 px-2.5 py-1 rounded-md bg-white dark:bg-slate-800 border border-slate-300 dark:border-slate-700 hover:border-brand-500 text-xs font-semibold text-slate-800 dark:text-slate-100 cursor-pointer shadow-sm shrink-0"
          >
            {Icon && <Icon className="w-3.5 h-3.5 text-brand-600 dark:text-brand-400" />}
            <span>{win.title}</span>
            {win.isDirty && (
              <span
                title={win.dirtyMessage || 'Cambios sin guardar'}
                className="w-2 h-2 rounded-full bg-amber-500 shrink-0"
              />
            )}
            <Maximize2 className="w-3 h-3 text-slate-400 ml-0.5" />
            <button
              type="button"
              onClick={(e) => {
                e.stopPropagation();
                requestCloseWindow(win.id);
              }}
              aria-label={`Cerrar ${win.title}`}
              className="p-0.5 rounded hover:bg-red-100 hover:text-red-700 dark:hover:bg-red-900/60 text-slate-400"
            >
              <X className="w-3 h-3" />
            </button>
          </div>
        );
      })}
    </footer>
  );
}
