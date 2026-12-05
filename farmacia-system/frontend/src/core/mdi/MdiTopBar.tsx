import React from 'react';
import {
  AlertCircle,
  CheckCircle2,
  Columns2,
  LogOut,
  Moon,
  Plus,
  RefreshCw,
  Settings,
  Sun,
  UserCheck,
  Wifi,
  WifiOff,
} from 'lucide-react';
import { useAppShared } from '../context/AppSharedContext';
import { getLauncherModules } from './moduleRegistry';
import { useWindowManager } from './WindowManagerContext';

export default function MdiTopBar() {
  const {
    warehouseId,
    setWarehouseId,
    masters,
    darkMode,
    setDarkMode,
    currentUser,
    hasAnyPermission,
    logout,
    hasOpenCashSession,
    isOnline,
    offlineQueueCount,
    syncOfflineQueue,
  } = useAppShared();
  const { windows, activeWindowId, layoutMode, openModule, toggleSplitView } = useWindowManager();

  const launcherModules = getLauncherModules().filter(
    (m) => m.id !== 'settings' && hasAnyPermission(m.requiredAnyPermissions),
  );
  const activeWin = windows.find((w) => w.id === activeWindowId);
  const settingsActive = activeWin?.moduleId === 'settings';

  return (
    <header className="shrink-0 h-12 border-b border-[var(--surface-border)] bg-white dark:bg-slate-900 px-3 flex items-center justify-between gap-2.5">
      {/* Marca clínica estilo referencia */}
      <div className="flex items-center gap-2.5 shrink-0">
        <div className="h-8 w-8 rounded-lg bg-brand-600 flex items-center justify-center font-extrabold text-white text-xs shadow-sm">
          SF
        </div>
        <div className="hidden sm:block leading-tight">
          <div className="text-[13px] font-extrabold tracking-tight text-slate-900 dark:text-white">
            SOSFAR Clínico
          </div>
          <div className="text-[10px] text-slate-500 dark:text-slate-400 font-medium">
            Botica · Mostrador
          </div>
        </div>
      </div>

      {/* Lanzador de módulos en píldoras limpias estilo referencia */}
      <nav
        className="flex items-center gap-1.5 overflow-x-auto no-scrollbar"
        aria-label="Módulos del sistema"
      >
        {launcherModules.map((mod) => {
          const Icon = mod.icon;
          const openCount = windows.filter((w) => w.moduleId === mod.id).length;
          const isModuleFocused = activeWin?.moduleId === mod.id;

          return (
            <div
              key={mod.id}
              className={`shrink-0 inline-flex items-center rounded-lg border transition-colors ${
                isModuleFocused
                  ? 'bg-brand-50 dark:bg-brand-900/40 text-brand-700 dark:text-brand-200 border-brand-300 dark:border-brand-600 shadow-sm'
                  : 'bg-white dark:bg-slate-800/80 text-slate-700 dark:text-slate-200 border-[var(--surface-border)] hover:bg-[var(--surface-tint)] dark:hover:bg-slate-800'
              }`}
            >
              <button
                type="button"
                onClick={() => openModule(mod.id)}
                title={`${mod.title} (${mod.shortcut || ''}) — ${mod.description}`}
                className="flex items-center gap-1.5 px-2.5 py-1.5 text-xs font-semibold focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-brand-600 rounded-l-lg"
              >
                <Icon
                  className={`w-3.5 h-3.5 shrink-0 ${
                    isModuleFocused ? 'text-brand-600 dark:text-brand-300' : 'text-slate-500 dark:text-slate-400'
                  }`}
                />
                <span className="hidden 2xl:inline">{mod.title}</span>
                <span className="2xl:hidden">{mod.shortTitle}</span>
                {openCount > 0 && (
                  <span
                    className={`min-w-[18px] h-[18px] px-1 inline-flex items-center justify-center rounded-full text-[10px] font-bold tabular-nums ${
                      isModuleFocused
                        ? 'bg-brand-600 text-white'
                        : 'bg-[var(--surface-tint)] text-slate-700 dark:bg-slate-700 dark:text-slate-200'
                    }`}
                  >
                    {openCount}
                  </span>
                )}
              </button>

              {mod.allowMultiple && (
                <button
                  type="button"
                  onClick={() => openModule(mod.id, { forceNew: true })}
                  title={`Abrir otra ventana de ${mod.title}`}
                  aria-label={`Nueva ventana de ${mod.title}`}
                  className={`px-1 py-1.5 border-l text-xs rounded-r-lg transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-brand-600 ${
                    isModuleFocused
                      ? 'border-brand-200 dark:border-brand-700 hover:bg-brand-100 dark:hover:bg-brand-800/60 text-brand-700 dark:text-brand-200'
                      : 'border-[var(--surface-border)] hover:bg-[var(--surface-tint)] dark:hover:bg-slate-700 text-slate-400'
                  }`}
                >
                  <Plus className="w-3 h-3" />
                </button>
              )}
            </div>
          );
        })}
      </nav>

      {/* Controles Globales Compactos */}
      <div className="flex items-center gap-1.5 shrink-0">
        <button
          type="button"
          onClick={toggleSplitView}
          title="Alternar pantalla dividida (Alt+S)"
          className={`flex items-center gap-1 px-2 py-1.5 rounded-lg text-xs font-semibold border transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-brand-600 ${
            layoutMode === 'split'
              ? 'bg-brand-600 text-white border-brand-700'
              : 'bg-white dark:bg-slate-800 text-slate-700 dark:text-slate-200 border-[var(--surface-border)] hover:bg-[var(--surface-tint)]'
          }`}
        >
          <Columns2 className="w-3.5 h-3.5" />
          <span className="hidden xl:inline">{layoutMode === 'split' ? 'Dividida' : 'Dividir'}</span>
        </button>

        <button
          type="button"
          onClick={() => openModule('customers')}
          title="Ver o gestionar turno de caja"
          className={`flex items-center gap-1 px-2 py-1.5 rounded-lg border text-[11px] font-semibold transition-colors ${
            hasOpenCashSession
              ? 'bg-emerald-50 text-emerald-800 border-emerald-200 dark:bg-emerald-950/70 dark:text-emerald-200 dark:border-emerald-800'
              : 'bg-red-50 text-red-800 border-red-200 dark:bg-red-950/70 dark:text-red-200 dark:border-red-800'
          }`}
        >
          {hasOpenCashSession ? (
            <CheckCircle2 className="w-3.5 h-3.5 text-emerald-600 dark:text-emerald-400" />
          ) : (
            <AlertCircle className="w-3.5 h-3.5 text-red-600 dark:text-red-400" />
          )}
          <span className="hidden xl:inline">
            {hasOpenCashSession ? 'Caja abierta' : 'Caja cerrada'}
          </span>
        </button>

        <select
          id="wh-select"
          aria-label="Almacén activo"
          value={warehouseId}
          onChange={(e) => setWarehouseId(Number(e.target.value))}
          className="bg-[var(--surface-tint)] dark:bg-slate-800 border border-[var(--surface-border)] rounded-lg px-2 py-1.5 text-xs font-semibold text-slate-800 dark:text-slate-100 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-brand-600 max-w-[160px]"
        >
          {masters.warehouses?.map((w: any) => (
            <option key={w.id} value={w.id}>
              {w.code} — {w.name}
            </option>
          ))}
        </select>

        {/* Indicador de conectividad / Cola offline */}
        {offlineQueueCount > 0 ? (
          <button
            type="button"
            onClick={syncOfflineQueue}
            title="Sincronizar operaciones guardadas offline"
            className="flex items-center gap-1 px-2 py-1.5 rounded-lg border border-amber-300 bg-amber-50 text-amber-800 dark:bg-amber-950/60 dark:border-amber-700 dark:text-amber-300 text-[11px] font-bold"
          >
            {isOnline ? <RefreshCw className="w-3 h-3" /> : <WifiOff className="w-3 h-3" />}
            <span>Cola ({offlineQueueCount})</span>
          </button>
        ) : (
          <span
            title={isOnline ? 'Conexión activa con servidor' : 'Sin conexión — modo contingencia activo'}
            className={`hidden md:inline-flex items-center gap-1 px-2 py-1 rounded-lg border text-[10px] font-semibold ${
              isOnline
                ? 'border-emerald-200 bg-emerald-50/70 text-emerald-700 dark:bg-emerald-950/40 dark:border-emerald-800 dark:text-emerald-300'
                : 'border-amber-300 bg-amber-50 text-amber-800 dark:bg-amber-950/60 dark:border-amber-700 dark:text-amber-300'
            }`}
          >
            {isOnline ? <Wifi className="w-3 h-3" /> : <WifiOff className="w-3 h-3" />}
            <span>{isOnline ? 'Online' : 'Offline'}</span>
          </span>
        )}

        {/* Acceso directo a Configuración de tema y fondo */}
        <button
          type="button"
          onClick={() => openModule('settings')}
          title="Configuración de tema, color e imagen de fondo (Alt+9)"
          aria-label="Abrir configuración de apariencia"
          className={`p-1.5 rounded-lg border transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-brand-600 ${
            settingsActive
              ? 'bg-brand-600 text-white border-brand-700'
              : 'bg-white dark:bg-slate-800 text-slate-600 dark:text-slate-200 border-[var(--surface-border)] hover:bg-[var(--surface-tint)]'
          }`}
        >
          <Settings className="w-3.5 h-3.5" />
        </button>

        <button
          type="button"
          onClick={() => setDarkMode(!darkMode)}
          title={darkMode ? 'Modo Claro (Turno Día)' : 'Modo Oscuro (Turno Noche)'}
          aria-label="Alternar tema claro u oscuro"
          className="p-1.5 rounded-lg border border-[var(--surface-border)] bg-white dark:bg-slate-800 text-slate-600 dark:text-slate-200 hover:bg-[var(--surface-tint)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-brand-600"
        >
          {darkMode ? <Sun className="w-3.5 h-3.5 text-amber-400" /> : <Moon className="w-3.5 h-3.5" />}
        </button>

        {currentUser && (
          <button
            type="button"
            onClick={() => openModule('settings', { forceNew: true, params: { initialTab: 'PROFILE' } })}
            title="Editar mi perfil y contraseña"
            className="hidden lg:flex items-center gap-1.5 px-2.5 py-1.5 rounded-lg border border-[var(--surface-border)] bg-[var(--surface-tint)] text-[11px] font-semibold text-slate-700 dark:text-slate-200 hover:border-brand-300"
          >
            <UserCheck className="w-3.5 h-3.5 text-brand-600 shrink-0" />
            <span>{currentUser.username}</span>
            <span className="text-[10px] px-1 rounded bg-white dark:bg-slate-900 border border-[var(--surface-border)] font-mono">
              {currentUser.roles[0] || 'USER'}
            </span>
          </button>
        )}

        <button
          type="button"
          onClick={logout}
          title="Cerrar sesión"
          aria-label="Cerrar sesión"
          className="flex items-center gap-1 px-2 py-1.5 rounded-lg border border-[var(--surface-border)] bg-white dark:bg-slate-800 text-slate-700 dark:text-slate-200 hover:bg-red-50 hover:text-red-700 hover:border-red-300 dark:hover:bg-red-950/60 dark:hover:text-red-300 text-xs font-semibold transition-colors"
        >
          <LogOut className="w-3.5 h-3.5" />
          <span className="hidden 2xl:inline">Salir</span>
        </button>
      </div>
    </header>
  );
}
