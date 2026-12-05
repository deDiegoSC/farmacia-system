import React, { useEffect, useMemo, useState } from 'react';
import { CornerDownLeft, Search, X } from 'lucide-react';
import { Modal } from '../../components/ui/DesignSystem';
import { useAppShared } from '../context/AppSharedContext';
import { getLauncherModules, getModule } from './moduleRegistry';
import { useWindowManager } from './WindowManagerContext';

interface SearchEntry {
  kind: 'tab' | 'module';
  key: string;
  title: string;
  subtitle?: string;
  icon: React.ComponentType<{ className?: string }>;
  windowId?: string;
  moduleId: string;
  isDirty?: boolean;
  isActive?: boolean;
}

export default function TabQuickSearch() {
  const { hasAnyPermission } = useAppShared();
  const { windows, activeWindowId, focusWindow, openModule, requestCloseWindow } = useWindowManager();
  const [open, setOpen] = useState(false);
  const [query, setQuery] = useState('');
  const [selectedIndex, setSelectedIndex] = useState(0);

  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'k') {
        e.preventDefault();
        setOpen((prev) => {
          const next = !prev;
          if (next) {
            setQuery('');
            setSelectedIndex(0);
          }
          return next;
        });
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, []);

  const entries = useMemo(() => {
    const q = query.trim().toLowerCase();

    const openTabs: SearchEntry[] = windows
      .filter((w) => {
        if (!q) return true;
        return [w.title, w.subtitle, w.moduleId]
          .filter(Boolean)
          .some((v) => String(v).toLowerCase().includes(q));
      })
      .map((w) => {
        const mod = getModule(w.moduleId);
        return {
          kind: 'tab',
          key: `tab:${w.id}`,
          title: w.title,
          subtitle: w.subtitle || mod?.title || w.moduleId,
          icon: mod?.icon || Search,
          windowId: w.id,
          moduleId: w.moduleId,
          isDirty: w.isDirty,
          isActive: w.id === activeWindowId && !w.isMinimized,
        };
      });

    const modules: SearchEntry[] = getLauncherModules()
      .filter((m) => hasAnyPermission(m.requiredAnyPermissions))
      .filter((m) => {
        if (!q) return true;
        return [m.title, m.shortTitle, m.description, m.id]
          .filter(Boolean)
          .some((v) => String(v).toLowerCase().includes(q));
      })
      .map((m) => ({
        kind: 'module',
        key: `mod:${m.id}`,
        title: m.title,
        subtitle: m.description,
        icon: m.icon,
        moduleId: m.id,
      }));

    return [...openTabs, ...modules];
  }, [query, windows, activeWindowId, hasAnyPermission]);

  useEffect(() => {
    setSelectedIndex(0);
  }, [query, open]);

  const executeEntry = (entry: SearchEntry) => {
    if (entry.kind === 'tab' && entry.windowId) {
      focusWindow(entry.windowId);
    } else {
      openModule(entry.moduleId);
    }
    setOpen(false);
    setQuery('');
  };

  const handleInputKeyDown = (e: React.KeyboardEvent<HTMLInputElement>) => {
    if (entries.length === 0) return;
    if (e.key === 'ArrowDown') {
      e.preventDefault();
      setSelectedIndex((prev) => (prev + 1) % entries.length);
    } else if (e.key === 'ArrowUp') {
      e.preventDefault();
      setSelectedIndex((prev) => (prev - 1 + entries.length) % entries.length);
    } else if (e.key === 'Enter') {
      e.preventDefault();
      const target = entries[selectedIndex] || entries[0];
      if (target) executeEntry(target);
    }
  };

  const openTabsList = entries.filter((e) => e.kind === 'tab');
  const modulesList = entries.filter((e) => e.kind === 'module');

  return (
    <>
      <button
        type="button"
        onClick={() => {
          setQuery('');
          setSelectedIndex(0);
          setOpen(true);
        }}
        title="Buscar pestañas abiertas o abrir módulo (Ctrl+K)"
        aria-label="Buscar pestañas y módulos"
        className="px-2 py-1 rounded bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 text-slate-600 dark:text-slate-300 hover:bg-slate-50 dark:hover:bg-slate-700 inline-flex items-center gap-1.5 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-brand-600"
      >
        <Search className="w-3 h-3 text-brand-600 shrink-0" aria-hidden="true" />
        <span className="hidden md:inline font-medium">Buscar tab</span>
        <kbd className="hidden lg:inline-block px-1 py-0 text-[9px] font-mono rounded bg-slate-100 dark:bg-slate-900 border border-slate-300 dark:border-slate-600 text-slate-500">
          Ctrl+K
        </kbd>
      </button>

      <Modal
        open={open}
        onClose={() => setOpen(false)}
        title="Buscador de Pestañas y Módulos"
        subtitle="Use ↑ / ↓ y Enter para saltar a una pestaña abierta o abrir un módulo"
        maxWidth="max-w-lg"
      >
        <div className="space-y-3 text-xs">
          <div className="relative">
            <Search
              className="w-4 h-4 text-slate-400 absolute left-3 top-1/2 -translate-y-1/2 pointer-events-none"
              aria-hidden="true"
            />
            <input
              type="search"
              autoFocus
              value={query}
              onChange={(e) => setQuery(e.target.value)}
              onKeyDown={handleInputKeyDown}
              placeholder="Buscar pestaña abierta, ficha de producto o módulo..."
              aria-label="Buscar pestaña o módulo"
              className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-900 pl-9 pr-3 py-2 text-slate-900 dark:text-white focus:outline-none focus:ring-2 focus:ring-brand-600"
            />
          </div>

          <div className="max-h-72 overflow-y-auto space-y-3 pr-0.5">
            {openTabsList.length > 0 && (
              <div className="space-y-1">
                <div className="text-[10px] font-extrabold uppercase tracking-wider text-slate-400 px-1">
                  Pestañas Abiertas ({openTabsList.length})
                </div>
                {openTabsList.map((entry) => {
                  const globalIdx = entries.indexOf(entry);
                  const isSel = globalIdx === selectedIndex;
                  const Icon = entry.icon;
                  return (
                    <div
                      key={entry.key}
                      className={`flex items-center justify-between gap-2 rounded-lg border transition-colors ${
                        isSel
                          ? 'bg-brand-50 dark:bg-brand-950/50 border-brand-400 dark:border-brand-700'
                          : 'border-transparent hover:bg-slate-50 dark:hover:bg-slate-800/70'
                      }`}
                    >
                      <button
                        type="button"
                        onClick={() => executeEntry(entry)}
                        onMouseEnter={() => setSelectedIndex(globalIdx)}
                        className="flex-1 flex items-center gap-2.5 px-2.5 py-2 text-left min-w-0"
                      >
                        <Icon className="w-4 h-4 text-brand-600 shrink-0" />
                        <div className="min-w-0 flex-1">
                          <div className="font-bold text-slate-900 dark:text-white truncate flex items-center gap-1.5">
                            <span className="truncate">{entry.title}</span>
                            {entry.isActive && (
                              <span className="text-[9px] px-1.5 py-0 rounded bg-brand-600 text-white font-bold shrink-0">
                                ACTIVA
                              </span>
                            )}
                            {entry.isDirty && (
                              <span className="w-2 h-2 rounded-full bg-amber-500 shrink-0" title="Cambios sin guardar" />
                            )}
                          </div>
                          {entry.subtitle && (
                            <div className="text-[11px] text-slate-500 dark:text-slate-400 truncate">
                              {entry.subtitle}
                            </div>
                          )}
                        </div>
                        {isSel && <CornerDownLeft className="w-3.5 h-3.5 text-brand-600 shrink-0" />}
                      </button>
                      {entry.windowId && (
                        <button
                          type="button"
                          onClick={(e) => {
                            e.stopPropagation();
                            requestCloseWindow(entry.windowId!);
                          }}
                          title={`Cerrar ${entry.title}`}
                          aria-label={`Cerrar ${entry.title}`}
                          className="mr-2 p-1 rounded text-slate-400 hover:bg-red-100 hover:text-red-700 dark:hover:bg-red-900/50 dark:hover:text-red-300"
                        >
                          <X className="w-3.5 h-3.5" />
                        </button>
                      )}
                    </div>
                  );
                })}
              </div>
            )}

            {modulesList.length > 0 && (
              <div className="space-y-1">
                <div className="text-[10px] font-extrabold uppercase tracking-wider text-slate-400 px-1">
                  Módulos del Sistema ({modulesList.length})
                </div>
                {modulesList.map((entry) => {
                  const globalIdx = entries.indexOf(entry);
                  const isSel = globalIdx === selectedIndex;
                  const Icon = entry.icon;
                  return (
                    <button
                      key={entry.key}
                      type="button"
                      onClick={() => executeEntry(entry)}
                      onMouseEnter={() => setSelectedIndex(globalIdx)}
                      className={`w-full flex items-center gap-2.5 px-2.5 py-2 rounded-lg border text-left transition-colors ${
                        isSel
                          ? 'bg-brand-50 dark:bg-brand-950/50 border-brand-400 dark:border-brand-700'
                          : 'border-transparent hover:bg-slate-50 dark:hover:bg-slate-800/70'
                      }`}
                    >
                      <Icon className="w-4 h-4 text-slate-500 dark:text-slate-400 shrink-0" />
                      <div className="min-w-0 flex-1">
                        <div className="font-semibold text-slate-900 dark:text-white truncate">{entry.title}</div>
                        {entry.subtitle && (
                          <div className="text-[11px] text-slate-500 dark:text-slate-400 truncate">
                            {entry.subtitle}
                          </div>
                        )}
                      </div>
                      {isSel && <CornerDownLeft className="w-3.5 h-3.5 text-brand-600 shrink-0" />}
                    </button>
                  );
                })}
              </div>
            )}

            {entries.length === 0 && (
              <div className="py-6 text-center text-slate-500 dark:text-slate-400">
                No se encontraron pestañas ni módulos para &ldquo;{query}&rdquo;.
              </div>
            )}
          </div>
        </div>
      </Modal>
    </>
  );
}
