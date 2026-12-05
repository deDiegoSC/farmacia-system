import React from 'react';
import { ArrowLeftRight, Columns2, Maximize2, Minimize2, Minus, X } from 'lucide-react';
import { getModule } from './moduleRegistry';
import TabQuickSearch from './TabQuickSearch';
import { useWindowManager } from './WindowManagerContext';

export default function MdiTabBar() {
  const {
    windows,
    activeWindowId,
    layoutMode,
    split,
    focusWindow,
    minimizeWindow,
    toggleMaximizeWindow,
    requestCloseWindow,
    toggleSplitView,
    swapSplitPanes,
  } = useWindowManager();

  const activeWin = windows.find((w) => w.id === activeWindowId && !w.isMinimized);

  return (
    <div className="shrink-0 bg-[var(--surface-tint)] border-b border-[var(--surface-border)] px-3 pt-1 flex items-end justify-between gap-2 select-none">
      {/* Pestañas limpias fundidas con el área de trabajo */}
      <div
        className="flex-1 flex items-end gap-1 overflow-x-auto pb-0"
        role="tablist"
        aria-label="Ventanas abiertas"
      >
        {windows.length === 0 ? (
          <span className="text-[11px] text-slate-500 dark:text-slate-400 px-2 pb-1.5">
            No hay ventanas abiertas — seleccione un módulo arriba para comenzar.
          </span>
        ) : (
          windows.map((win, idx) => {
            const mod = getModule(win.moduleId);
            const Icon = mod?.icon;
            const isActive = win.id === activeWindowId && !win.isMinimized;
            const isLeft = layoutMode === 'split' && split.leftWindowId === win.id;
            const isRight = layoutMode === 'split' && split.rightWindowId === win.id;

            const handleTabKeyDown = (e: React.KeyboardEvent) => {
              if (e.key === 'ArrowRight' && windows.length > 1) {
                e.preventDefault();
                focusWindow(windows[(idx + 1) % windows.length].id);
              } else if (e.key === 'ArrowLeft' && windows.length > 1) {
                e.preventDefault();
                focusWindow(windows[(idx - 1 + windows.length) % windows.length].id);
              }
            };

            return (
              <div
                key={win.id}
                role="presentation"
                className={`group shrink-0 max-w-[235px] flex items-center rounded-t-lg border border-b-0 text-xs transition-colors ${
                  isActive
                    ? 'bg-white dark:bg-slate-900 border-[var(--surface-border)] text-slate-900 dark:text-white font-semibold border-t-2 border-t-brand-600'
                    : win.isMinimized
                      ? 'bg-white/40 dark:bg-slate-900/40 border-transparent text-slate-500 dark:text-slate-400 hover:bg-white/70'
                      : 'bg-white/60 dark:bg-slate-800/60 border-transparent text-slate-600 dark:text-slate-300 hover:bg-white dark:hover:bg-slate-800'
                }`}
              >
                <button
                  type="button"
                  role="tab"
                  aria-selected={isActive}
                  onClick={() => focusWindow(win.id)}
                  onKeyDown={handleTabKeyDown}
                  title={
                    win.isDirty
                      ? `${win.title} — Cambios sin guardar`
                      : `${win.title}${win.subtitle ? ` (${win.subtitle})` : ''}`
                  }
                  className="flex items-center gap-1.5 pl-3 pr-1.5 py-1.5 min-w-0 flex-1 text-left rounded-tl-lg focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-brand-600"
                >
                  {Icon && (
                    <Icon
                      aria-hidden="true"
                      className={`w-3.5 h-3.5 shrink-0 ${
                        isActive ? 'text-brand-600 dark:text-brand-400' : 'text-slate-400'
                      }`}
                    />
                  )}

                  <span className="truncate">{win.title}</span>

                  {win.isDirty && (
                    <span
                      title={win.dirtyMessage || 'Cambios sin guardar'}
                      aria-label="Cambios sin guardar"
                      className="w-2 h-2 rounded-full bg-amber-500 shrink-0"
                    />
                  )}

                  {isLeft && (
                    <span className="px-1 py-0 text-[9px] font-bold rounded bg-brand-100 text-brand-800 dark:bg-brand-900 dark:text-brand-200 shrink-0">
                      IZQ
                    </span>
                  )}
                  {isRight && (
                    <span className="px-1 py-0 text-[9px] font-bold rounded bg-emerald-100 text-emerald-800 dark:bg-emerald-900 dark:text-emerald-200 shrink-0">
                      DER
                    </span>
                  )}
                  {win.isMinimized && (
                    <Minus className="w-3 h-3 text-slate-400 shrink-0" aria-label="Minimizada" />
                  )}
                </button>

                <button
                  type="button"
                  onClick={() => requestCloseWindow(win.id)}
                  aria-label={`Cerrar ${win.title}`}
                  className="mr-1.5 p-0.5 rounded hover:bg-red-100 hover:text-red-700 dark:hover:bg-red-900/60 dark:hover:text-red-300 text-slate-400 opacity-70 group-hover:opacity-100 focus-visible:opacity-100 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-brand-600 shrink-0"
                >
                  <X className="w-3 h-3" aria-hidden="true" />
                </button>
              </div>
            );
          })
        )}
      </div>

      {/* Controles discretos de la ventana activa y Split View */}
      <div className="shrink-0 flex items-center gap-1 pb-1 text-[11px]">
        <TabQuickSearch />
        {layoutMode === 'single' && activeWin && (
          <>
            <button
              type="button"
              onClick={() => minimizeWindow(activeWin.id)}
              title="Minimizar ventana activa (Alt+M)"
              aria-label="Minimizar ventana activa"
              className="p-1 rounded bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 text-slate-600 dark:text-slate-300 hover:bg-slate-50"
            >
              <Minus className="w-3 h-3" />
            </button>
            <button
              type="button"
              onClick={() => toggleMaximizeWindow(activeWin.id)}
              title={activeWin.isMaximized ? 'Restaurar ventana' : 'Maximizar ventana'}
              aria-label="Maximizar ventana activa"
              className="p-1 rounded bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 text-slate-600 dark:text-slate-300 hover:bg-slate-50"
            >
              {activeWin.isMaximized ? (
                <Minimize2 className="w-3 h-3" />
              ) : (
                <Maximize2 className="w-3 h-3" />
              )}
            </button>
          </>
        )}

        {layoutMode === 'split' && (
          <button
            type="button"
            onClick={swapSplitPanes}
            title="Intercambiar panel izquierdo y derecho"
            className="px-2 py-1 rounded bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 text-slate-700 dark:text-slate-200 hover:bg-slate-50 font-medium inline-flex items-center gap-1"
          >
            <ArrowLeftRight className="w-3 h-3" />
            <span className="hidden sm:inline">Intercambiar</span>
          </button>
        )}

        <button
          type="button"
          onClick={toggleSplitView}
          className={`px-2 py-1 rounded border font-medium inline-flex items-center gap-1 ${
            layoutMode === 'split'
              ? 'bg-brand-600 text-white border-brand-700'
              : 'bg-white dark:bg-slate-800 text-slate-600 dark:text-slate-300 border-slate-200 dark:border-slate-700 hover:bg-slate-50'
          }`}
        >
          <Columns2 className="w-3 h-3" />
          <span className="hidden sm:inline">
            {layoutMode === 'split' ? 'Unificar' : 'Dividir'}
          </span>
        </button>
      </div>
    </div>
  );
}
