import React, { useEffect, useRef, useState } from 'react';
import {
  AlertCircle,
  Maximize2,
  Minimize2,
  Minus,
  PanelLeft,
  PanelRight,
  X,
} from 'lucide-react';
import { useAppShared } from '../context/AppSharedContext';
import { getLauncherModules, getModule } from './moduleRegistry';
import { MdiWindowInstance } from './types';
import { useWindowManager } from './WindowManagerContext';

interface FrameProps {
  win: MdiWindowInstance;
  isActive: boolean;
  isVisible: boolean;
  showTitleBar: boolean;
  isSplitMode: boolean;
  isLeftPane: boolean;
  isRightPane: boolean;
  style: React.CSSProperties;
}

function MdiWindowFrame({
  win,
  isActive,
  isVisible,
  showTitleBar,
  isSplitMode,
  isLeftPane,
  isRightPane,
  style,
}: FrameProps) {
  const {
    focusWindow,
    minimizeWindow,
    toggleMaximizeWindow,
    requestCloseWindow,
    assignToSplitPane,
  } = useWindowManager();

  const mod = getModule(win.moduleId);
  if (!mod) return null;

  const ModuleComponent = mod.component;
  const Icon = mod.icon;

  return (
    <section
      aria-label={win.title}
      style={{
        ...style,
        backgroundColor: 'var(--panel-bg)',
      }}
      onMouseDownCapture={() => {
        if (!isActive) {
          focusWindow(win.id);
        }
      }}
      className={`flex flex-col overflow-hidden transition-shadow ${isVisible ? '' : 'hidden'} ${
        win.isMaximized
          ? 'border-0 rounded-none'
          : `border rounded-xl shadow-[0_2px_8px_rgba(15,23,42,0.05)] ${
              isActive
                ? 'border-brand-300 dark:border-brand-700 ring-1 ring-brand-500/15'
                : 'border-[var(--surface-border)]'
            }`
      }`}
    >
      {/* Cabecera de ventana estilo referencia con controles [-][□][×] */}
      {showTitleBar && (
        <div
          onDoubleClick={() => toggleMaximizeWindow(win.id)}
          className={`shrink-0 h-9 px-3 border-b border-[var(--surface-border)] flex items-center justify-between gap-2 select-none ${
            isActive
              ? 'bg-[var(--surface-tint)]'
              : 'bg-[var(--surface-tint)]/60 dark:bg-slate-800/70'
          }`}
        >
          <div className="flex items-center gap-2 min-w-0">
            <Icon
              className={`w-4 h-4 shrink-0 ${
                isActive ? 'text-brand-600 dark:text-brand-400' : 'text-slate-500'
              }`}
            />
            <span className="text-[13px] font-bold text-slate-900 dark:text-white truncate">
              {win.title}
            </span>
            {win.subtitle && (
              <span className="text-[11px] text-slate-500 dark:text-slate-400 truncate hidden sm:inline">
                · {win.subtitle}
              </span>
            )}
            {win.isDirty && (
              <span
                title={win.dirtyMessage || 'Cambios sin guardar'}
                className="inline-flex items-center gap-1 px-1.5 py-0.5 rounded-md text-[10px] font-bold bg-amber-100 text-amber-900 border border-amber-300 dark:bg-amber-950 dark:text-amber-200 dark:border-amber-700 shrink-0"
              >
                <AlertCircle className="w-2.5 h-2.5" />
                Sin guardar
              </span>
            )}
          </div>

          <div className="flex items-center gap-1 shrink-0">
            {isSplitMode && (
              <>
                <button
                  type="button"
                  onClick={() => assignToSplitPane(win.id, 'left')}
                  title="Fijar en panel izquierdo"
                  aria-label="Fijar a la izquierda"
                  className={`w-6 h-6 inline-flex items-center justify-center rounded-md border transition-colors ${
                    isLeftPane
                      ? 'border-brand-300 bg-brand-50 text-brand-700 dark:bg-brand-900/50 dark:text-brand-300'
                      : 'border-[var(--surface-border)] bg-white dark:bg-slate-800 text-slate-500 hover:bg-slate-50'
                  }`}
                >
                  <PanelLeft className="w-3 h-3" />
                </button>

                <button
                  type="button"
                  onClick={() => assignToSplitPane(win.id, 'right')}
                  title="Fijar en panel derecho"
                  aria-label="Fijar a la derecha"
                  className={`w-6 h-6 inline-flex items-center justify-center rounded-md border transition-colors ${
                    isRightPane
                      ? 'border-emerald-300 bg-emerald-50 text-emerald-700 dark:bg-emerald-900/50 dark:text-emerald-300'
                      : 'border-[var(--surface-border)] bg-white dark:bg-slate-800 text-slate-500 hover:bg-slate-50'
                  }`}
                >
                  <PanelRight className="w-3 h-3" />
                </button>
              </>
            )}

            <button
              type="button"
              onClick={() => minimizeWindow(win.id)}
              title="Minimizar ventana (Alt+M)"
              aria-label={`Minimizar ${win.title}`}
              className="w-6 h-6 inline-flex items-center justify-center rounded-md border border-[var(--surface-border)] bg-white dark:bg-slate-800 text-slate-600 dark:text-slate-300 hover:bg-slate-50 dark:hover:bg-slate-700"
            >
              <Minus className="w-3 h-3" />
            </button>

            <button
              type="button"
              onClick={() => toggleMaximizeWindow(win.id)}
              title={win.isMaximized ? 'Restaurar tamaño' : 'Maximizar ventana'}
              aria-label={win.isMaximized ? `Restaurar ${win.title}` : `Maximizar ${win.title}`}
              className="w-6 h-6 inline-flex items-center justify-center rounded-md border border-[var(--surface-border)] bg-white dark:bg-slate-800 text-slate-600 dark:text-slate-300 hover:bg-slate-50 dark:hover:bg-slate-700"
            >
              {win.isMaximized ? (
                <Minimize2 className="w-3 h-3" />
              ) : (
                <Maximize2 className="w-3 h-3" />
              )}
            </button>

            <button
              type="button"
              onClick={() => requestCloseWindow(win.id)}
              title="Cerrar ventana (Alt+W)"
              aria-label={`Cerrar ${win.title}`}
              className="w-6 h-6 inline-flex items-center justify-center rounded-md border border-[var(--surface-border)] bg-white dark:bg-slate-800 text-slate-600 dark:text-slate-300 hover:bg-red-50 hover:text-red-700 hover:border-red-300 dark:hover:bg-red-900/60 dark:hover:text-red-300"
            >
              <X className="w-3 h-3" />
            </button>
          </div>
        </div>
      )}

      {/* Contenido vivo del modulo (sin iframes, Keep-Alive en memoria) */}
      <div className="flex-1 min-h-0 overflow-hidden">
        <React.Suspense
          fallback={
            <div className="p-6 text-xs font-semibold text-slate-500 dark:text-slate-400">
              Cargando módulo {win.title}...
            </div>
          }
        >
          <ModuleComponent
            windowId={win.id}
            isActive={isActive}
            isVisible={isVisible}
            params={win.params}
          />
        </React.Suspense>
      </div>
    </section>
  );
}

export default function MdiWorkspace() {
  const { appearance, hasAnyPermission } = useAppShared();
  const { windows, activeWindowId, layoutMode, split, openModule, setSplitRatio } =
    useWindowManager();
  const containerRef = useRef<HTMLDivElement>(null);
  const [draggingSplit, setDraggingSplit] = useState<boolean>(false);

  const maximizedWindow = windows.find((w) => w.isMaximized && !w.isMinimized);
  const anyVisible = windows.some((w) => !w.isMinimized);

  // Redimensionar paneles en Split View arrastrando el divisor
  useEffect(() => {
    if (!draggingSplit) return;
    const handleMouseMove = (e: MouseEvent) => {
      if (!containerRef.current) return;
      const rect = containerRef.current.getBoundingClientRect();
      if (rect.width <= 0) return;
      const pct = ((e.clientX - rect.left) / rect.width) * 100;
      setSplitRatio(Math.round(pct));
    };
    const handleMouseUp = () => setDraggingSplit(false);

    window.addEventListener('mousemove', handleMouseMove);
    window.addEventListener('mouseup', handleMouseUp);
    return () => {
      window.removeEventListener('mousemove', handleMouseMove);
      window.removeEventListener('mouseup', handleMouseUp);
    };
  }, [draggingSplit, setSplitRatio]);

  const patternClass =
    appearance.backgroundType === 'pattern' ? `bg-pattern-${appearance.patternId}` : '';

  const allowedLaunchers = getLauncherModules().filter((m) =>
    hasAnyPermission(m.requiredAnyPermissions),
  );

  return (
    <main
      ref={containerRef}
      style={{ backgroundColor: 'var(--canvas-bg)' }}
      className={`relative flex-1 min-h-0 overflow-hidden ${patternClass}`}
    >
      {/* Capa de imagen de fondo personalizada + velo protector */}
      {appearance.backgroundType === 'image' && appearance.backgroundImageUrl && (
        <>
          <div
            aria-hidden="true"
            className="pointer-events-none absolute inset-0 bg-cover bg-center scale-[1.03]"
            style={{
              backgroundImage: `url("${appearance.backgroundImageUrl}")`,
              filter: `blur(${appearance.backgroundBlurPx}px)`,
            }}
          />
          <div
            aria-hidden="true"
            className="pointer-events-none absolute inset-0"
            style={{
              backgroundColor: 'var(--canvas-bg)',
              opacity: appearance.backgroundOverlayOpacity / 100,
            }}
          />
        </>
      )}

      {/* Estado vacio cuando no hay ventanas visibles */}
      {!anyVisible && (
        <div className="relative z-10 h-full flex flex-col items-center justify-center p-6">
          <div
            style={{ backgroundColor: 'var(--panel-bg)' }}
            className="max-w-2xl w-full border border-[var(--surface-border)] rounded-2xl p-6 shadow-sm text-center space-y-4"
          >
            <div>
              <h2 className="text-base font-extrabold text-slate-900 dark:text-white">
                Escritorio de Trabajo Clínico (MDI)
              </h2>
              <p className="text-xs text-slate-500 dark:text-slate-400 mt-1">
                {windows.length > 0
                  ? 'Todas las ventanas abiertas están minimizadas en la barra inferior. Puede restaurarlas o abrir un nuevo módulo:'
                  : 'Seleccione un módulo para abrir una ventana de trabajo independiente:'}
              </p>
            </div>
            <div className="grid grid-cols-2 sm:grid-cols-3 gap-2.5 text-left">
              {allowedLaunchers.map((mod) => {
                const Icon = mod.icon;
                return (
                  <button
                    key={mod.id}
                    type="button"
                    onClick={() => openModule(mod.id)}
                    className="p-3 rounded-xl border border-[var(--surface-border)] bg-[var(--surface-tint)]/60 hover:bg-brand-50 hover:border-brand-300 dark:bg-slate-800 dark:hover:bg-slate-700 transition-colors text-left"
                  >
                    <div className="flex items-center gap-2 font-bold text-xs text-slate-900 dark:text-white">
                      <Icon className="w-4 h-4 text-brand-600 dark:text-brand-400" />
                      <span>{mod.title}</span>
                    </div>
                    <p className="text-[11px] text-slate-500 dark:text-slate-400 mt-1 line-clamp-2">
                      {mod.description}
                    </p>
                  </button>
                );
              })}
            </div>
          </div>
        </div>
      )}

      {/* UNICO .map() plano de todas las ventanas abiertas (nunca desmonta instancias al alternar o dividir) */}
      {windows.map((win) => {
        let isVisible = false;
        let isLeftPane = false;
        let isRightPane = false;
        let frameStyle: React.CSSProperties = { display: 'none' };

        if (maximizedWindow) {
          if (win.id === maximizedWindow.id) {
            isVisible = true;
            frameStyle = {
              position: 'absolute',
              inset: '0px',
              zIndex: 30,
            };
          }
        } else if (layoutMode === 'split' && split.leftWindowId && split.rightWindowId) {
          if (win.id === split.leftWindowId && !win.isMinimized) {
            isVisible = true;
            isLeftPane = true;
            frameStyle = {
              position: 'absolute',
              top: '10px',
              bottom: '10px',
              left: '10px',
              width: `calc(${split.ratio}% - 14px)`,
              zIndex: win.id === activeWindowId ? 20 : 10,
            };
          } else if (win.id === split.rightWindowId && !win.isMinimized) {
            isVisible = true;
            isRightPane = true;
            frameStyle = {
              position: 'absolute',
              top: '10px',
              bottom: '10px',
              right: '10px',
              width: `calc(${100 - split.ratio}% - 14px)`,
              zIndex: win.id === activeWindowId ? 20 : 10,
            };
          }
        } else if (win.id === activeWindowId && !win.isMinimized) {
          isVisible = true;
          frameStyle = {
            position: 'absolute',
            inset: '10px',
            zIndex: 15,
          };
        }

        const isActive = isVisible && win.id === activeWindowId;

        return (
          <MdiWindowFrame
            key={win.id}
            win={win}
            isActive={isActive}
            isVisible={isVisible}
            showTitleBar={true}
            isSplitMode={layoutMode === 'split' && !maximizedWindow}
            isLeftPane={isLeftPane}
            isRightPane={isRightPane}
            style={frameStyle}
          />
        );
      })}

      {/* Divisor vertical redimensionable en modo Split View */}
      {!maximizedWindow && layoutMode === 'split' && split.leftWindowId && split.rightWindowId && (
        <div
          role="separator"
          aria-orientation="vertical"
          title="Arrastre para ajustar el ancho de la pantalla dividida"
          onMouseDown={() => setDraggingSplit(true)}
          style={{ left: `calc(${split.ratio}% - 3px)` }}
          className={`absolute top-2.5 bottom-2.5 w-1.5 z-40 cursor-col-resize rounded-full transition-colors ${
            draggingSplit
              ? 'bg-brand-600'
              : 'bg-[var(--surface-border)] hover:bg-brand-500'
          }`}
        />
      )}
    </main>
  );
}
