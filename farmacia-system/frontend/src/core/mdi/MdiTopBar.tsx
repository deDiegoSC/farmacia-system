import React, { useEffect, useMemo, useRef, useState } from 'react';
import {
  AlertCircle,
  Building2,
  CheckCircle2,
  ChevronDown,
  Database,
  FileCheck2,
  LayoutGrid,
  LogOut,
  MonitorCog,
  Moon,
  Palette,
  Plus,
  RefreshCw,
  Settings,
  Shield,
  Sun,
  Truck,
  UserCheck,
  Users,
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
    hasPermission,
    hasAnyPermission,
    logout,
    hasOpenCashSession,
    isOnline,
    offlineQueueCount,
    syncOfflineQueue,
  } = useAppShared();
  const { windows, activeWindowId, openModule } = useWindowManager();

  const isAdmin = hasPermission('USERS_ADMIN');
  const canManageMasters = hasPermission('CATALOG_WRITE') || isAdmin;

  const launcherModules = useMemo(
    () =>
      getLauncherModules().filter(
        (m) => m.id !== 'settings' && hasAnyPermission(m.requiredAnyPermissions),
      ),
    [hasAnyPermission],
  );

  const activeWin = windows.find((w) => w.id === activeWindowId);
  const settingsActive = activeWin?.moduleId === 'settings';

  const navRef = useRef<HTMLDivElement>(null);
  const moreMenuRef = useRef<HTMLDivElement>(null);
  const userMenuRef = useRef<HTMLDivElement>(null);

  const [navWidth, setNavWidth] = useState<number>(900);
  const [moreOpen, setMoreOpen] = useState<boolean>(false);
  const [userMenuOpen, setUserMenuOpen] = useState<boolean>(false);

  useEffect(() => {
    const el = navRef.current;
    if (!el) return;

    const measure = () => setNavWidth(el.clientWidth || 0);
    measure();

    if (typeof ResizeObserver !== 'undefined') {
      const ro = new ResizeObserver((entries) => {
        for (const entry of entries) {
          setNavWidth(entry.contentRect.width);
        }
      });
      ro.observe(el);
      return () => ro.disconnect();
    }

    window.addEventListener('resize', measure);
    return () => window.removeEventListener('resize', measure);
  }, []);

  useEffect(() => {
    if (!moreOpen && !userMenuOpen) return;

    const handleClickOutside = (e: MouseEvent) => {
      const target = e.target as Node;
      if (moreOpen && moreMenuRef.current && !moreMenuRef.current.contains(target)) {
        setMoreOpen(false);
      }
      if (userMenuOpen && userMenuRef.current && !userMenuRef.current.contains(target)) {
        setUserMenuOpen(false);
      }
    };
    const handleEsc = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        setMoreOpen(false);
        setUserMenuOpen(false);
      }
    };

    document.addEventListener('mousedown', handleClickOutside);
    window.addEventListener('keydown', handleEsc);
    return () => {
      document.removeEventListener('mousedown', handleClickOutside);
      window.removeEventListener('keydown', handleEsc);
    };
  }, [moreOpen, userMenuOpen]);

  const { visibleModules, overflowModules } = useMemo(() => {
    const ITEM_EST_WIDTH = 102;
    const MORE_BTN_WIDTH = 92;
    const totalNeeded = launcherModules.length * ITEM_EST_WIDTH;
    if (navWidth <= 0 || totalNeeded <= navWidth) {
      return { visibleModules: launcherModules, overflowModules: [] as typeof launcherModules };
    }
    const maxVisible = Math.max(1, Math.floor((navWidth - MORE_BTN_WIDTH) / ITEM_EST_WIDTH));
    if (maxVisible >= launcherModules.length) {
      return { visibleModules: launcherModules, overflowModules: [] as typeof launcherModules };
    }
    return {
      visibleModules: launcherModules.slice(0, maxVisible),
      overflowModules: launcherModules.slice(maxVisible),
    };
  }, [launcherModules, navWidth]);

  const activeInOverflow = overflowModules.some((m) => m.id === activeWin?.moduleId);

  const openSettingsSection = (
    initialTab: 'APPEARANCE' | 'PROFILE' | 'MASTERS' | 'COMPANY' | 'SUNAT' | 'SUPPLIERS' | 'REGISTERS' | 'USERS',
  ) => {
    setUserMenuOpen(false);
    openModule('settings', {
      params: { initialTab, _navTs: Date.now() },
    });
  };

  const openCatalogMasters = () => {
    setUserMenuOpen(false);
    openModule('catalog', {
      params: { initialTab: 'MASTERS', _navTs: Date.now() },
    });
  };

  return (
    <header className="relative z-40 shrink-0 h-12 border-b border-[var(--surface-border)] bg-white/95 dark:bg-slate-900/95 backdrop-blur-sm px-2.5 flex items-center gap-2">
      {/* Marca clínica */}
      <div className="flex items-center gap-2 shrink-0">
        <div className="h-8 w-8 rounded-lg bg-brand-600 flex items-center justify-center font-extrabold text-white text-xs shadow-sm">
          SF
        </div>
        <div className="hidden sm:block leading-tight">
          <div className="text-[13px] font-extrabold tracking-tight text-slate-900 dark:text-white">
            SOSFAR
          </div>
          <div className="hidden 2xl:block text-[10px] text-slate-500 dark:text-slate-400 font-medium">
            Botica · Mostrador
          </div>
        </div>
      </div>

      {/* Lanzador adaptativo de módulos (nunca empuja los controles de la derecha) */}
      <nav
        ref={navRef}
        className="flex-1 min-w-0 flex items-center gap-1"
        aria-label="Módulos del sistema"
      >
        {visibleModules.map((mod) => {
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
                className="flex items-center gap-1.5 px-2 py-1.5 text-xs font-semibold focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-brand-600 rounded-l-lg"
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
                    className={`min-w-[16px] h-[16px] px-1 inline-flex items-center justify-center rounded-full text-[10px] font-bold tabular-nums ${
                      isModuleFocused
                        ? 'bg-brand-600 text-white'
                        : 'bg-[var(--surface-tint)] text-slate-700 dark:bg-slate-700 dark:text-slate-200'
                    }`}
                  >
                    {openCount}
                  </span>
                )}
              </button>

              {mod.allowMultiple && isModuleFocused && (
                <button
                  type="button"
                  onClick={() => openModule(mod.id, { forceNew: true })}
                  title={`Abrir otra ventana de ${mod.title}`}
                  aria-label={`Nueva ventana de ${mod.title}`}
                  className="px-1 py-1.5 border-l border-brand-200 dark:border-brand-700 hover:bg-brand-100 dark:hover:bg-brand-800/60 text-brand-700 dark:text-brand-200 text-xs rounded-r-lg transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-brand-600"
                >
                  <Plus className="w-3 h-3" />
                </button>
              )}
            </div>
          );
        })}

        {overflowModules.length > 0 && (
          <div ref={moreMenuRef} className="relative shrink-0">
            <button
              type="button"
              onClick={() => {
                setUserMenuOpen(false);
                setMoreOpen((v) => !v);
              }}
              aria-expanded={moreOpen}
              aria-haspopup="menu"
              title="Más módulos del sistema"
              className={`inline-flex items-center gap-1 px-2 py-1.5 rounded-lg border text-xs font-bold transition-colors ${
                activeInOverflow || moreOpen
                  ? 'bg-brand-50 dark:bg-brand-900/40 text-brand-700 dark:text-brand-200 border-brand-300 dark:border-brand-600'
                  : 'bg-white dark:bg-slate-800 text-slate-700 dark:text-slate-200 border-[var(--surface-border)] hover:bg-[var(--surface-tint)]'
              }`}
            >
              <LayoutGrid className="w-3.5 h-3.5" aria-hidden="true" />
              <span>Más ({overflowModules.length})</span>
              <ChevronDown className="w-3 h-3" aria-hidden="true" />
            </button>

            {moreOpen && (
              <div
                role="menu"
                aria-label="Módulos adicionales"
                className="absolute left-0 top-full mt-1.5 w-64 rounded-xl border border-[var(--surface-border)] bg-white dark:bg-slate-900 shadow-xl p-1.5 space-y-0.5 z-50"
              >
                {overflowModules.map((mod) => {
                  const Icon = mod.icon;
                  const openCount = windows.filter((w) => w.moduleId === mod.id).length;
                  const focused = activeWin?.moduleId === mod.id;
                  return (
                    <div
                      key={mod.id}
                      className={`flex items-center justify-between gap-1 rounded-lg px-2 py-1.5 text-xs transition-colors ${
                        focused
                          ? 'bg-brand-50 dark:bg-brand-900/40 text-brand-700 dark:text-brand-200 font-bold'
                          : 'text-slate-700 dark:text-slate-200 hover:bg-[var(--surface-tint)] dark:hover:bg-slate-800'
                      }`}
                    >
                      <button
                        type="button"
                        role="menuitem"
                        onClick={() => {
                          setMoreOpen(false);
                          openModule(mod.id);
                        }}
                        className="flex-1 flex items-center gap-2 text-left min-w-0"
                      >
                        <Icon className="w-3.5 h-3.5 shrink-0 text-brand-600 dark:text-brand-400" />
                        <span className="truncate font-semibold">{mod.title}</span>
                        {mod.shortcut && (
                          <span className="ml-auto text-[10px] font-mono text-slate-400 shrink-0">
                            {mod.shortcut}
                          </span>
                        )}
                        {openCount > 0 && (
                          <span className="px-1.5 py-0 rounded-full text-[10px] font-bold bg-brand-600 text-white tabular-nums shrink-0">
                            {openCount}
                          </span>
                        )}
                      </button>
                      {mod.allowMultiple && (
                        <button
                          type="button"
                          onClick={() => {
                            setMoreOpen(false);
                            openModule(mod.id, { forceNew: true });
                          }}
                          title={`Abrir otra ventana de ${mod.title}`}
                          aria-label={`Nueva ventana de ${mod.title}`}
                          className="p-1 rounded hover:bg-brand-100 dark:hover:bg-slate-700 text-slate-500"
                        >
                          <Plus className="w-3 h-3" />
                        </button>
                      )}
                    </div>
                  );
                })}
              </div>
            )}
          </div>
        )}
      </nav>

      {/* Zona derecha siempre anclada y visible para cualquier rol (incl. ADMIN) */}
      <div className="shrink-0 flex items-center gap-1.5 pl-2 border-l border-[var(--surface-border)]">
        <button
          type="button"
          onClick={() => openModule('customers')}
          title={hasOpenCashSession ? 'Caja abierta — clic para gestionar turno' : 'Caja cerrada — clic para abrir turno'}
          className={`flex items-center gap-1 px-2 py-1.5 rounded-lg border text-[11px] font-semibold transition-colors ${
            hasOpenCashSession
              ? 'bg-emerald-50 text-emerald-800 border-emerald-200 dark:bg-emerald-950/70 dark:text-emerald-200 dark:border-emerald-800'
              : 'bg-red-50 text-red-800 border-red-200 dark:bg-red-950/70 dark:text-red-200 dark:border-red-800'
          }`}
        >
          {hasOpenCashSession ? (
            <CheckCircle2 className="w-3.5 h-3.5 text-emerald-600 dark:text-emerald-400 shrink-0" />
          ) : (
            <AlertCircle className="w-3.5 h-3.5 text-red-600 dark:text-red-400 shrink-0" />
          )}
          <span className="hidden 2xl:inline">
            {hasOpenCashSession ? 'Caja abierta' : 'Caja cerrada'}
          </span>
        </button>

        <select
          id="wh-select"
          aria-label="Almacén activo"
          value={warehouseId}
          onChange={(e) => setWarehouseId(Number(e.target.value))}
          className="bg-[var(--surface-tint)] dark:bg-slate-800 border border-[var(--surface-border)] rounded-lg px-2 py-1.5 text-xs font-semibold text-slate-800 dark:text-slate-100 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-brand-600 max-w-[110px] xl:max-w-[148px]"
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
            className={`hidden md:inline-flex items-center gap-1 px-1.5 py-1.5 rounded-lg border text-[10px] font-semibold ${
              isOnline
                ? 'border-emerald-200 bg-emerald-50/70 text-emerald-700 dark:bg-emerald-950/40 dark:border-emerald-800 dark:text-emerald-300'
                : 'border-amber-300 bg-amber-50 text-amber-800 dark:bg-amber-950/60 dark:border-amber-700 dark:text-amber-300'
            }`}
          >
            {isOnline ? <Wifi className="w-3 h-3" /> : <WifiOff className="w-3 h-3" />}
            <span className="hidden 2xl:inline">{isOnline ? 'Online' : 'Offline'}</span>
          </span>
        )}

        {/* Configuración rápida */}
        <button
          type="button"
          onClick={() => openModule('settings')}
          title="Configuración y Administración (Alt+9)"
          aria-label="Abrir configuración"
          className={`p-1.5 rounded-lg border transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-brand-600 ${
            settingsActive
              ? 'bg-brand-600 text-white border-brand-700'
              : 'bg-white dark:bg-slate-800 text-slate-600 dark:text-slate-200 border-[var(--surface-border)] hover:bg-[var(--surface-tint)]'
          }`}
        >
          <Settings className="w-3.5 h-3.5" />
        </button>

        {/* Modo día / noche */}
        <button
          type="button"
          onClick={() => setDarkMode(!darkMode)}
          title={darkMode ? 'Modo Claro (Turno Día)' : 'Modo Oscuro (Turno Noche)'}
          aria-label="Alternar tema claro u oscuro"
          className="p-1.5 rounded-lg border border-[var(--surface-border)] bg-white dark:bg-slate-800 text-slate-600 dark:text-slate-200 hover:bg-[var(--surface-tint)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-brand-600"
        >
          {darkMode ? <Sun className="w-3.5 h-3.5 text-amber-400" /> : <Moon className="w-3.5 h-3.5" />}
        </button>

        {/* Menú de Usuario y Gestión Directa */}
        {currentUser && (
          <div ref={userMenuRef} className="relative">
            <button
              type="button"
              onClick={() => {
                setMoreOpen(false);
                setUserMenuOpen((v) => !v);
              }}
              aria-expanded={userMenuOpen}
              aria-haspopup="menu"
              title="Mi perfil y accesos directos de administración"
              className={`flex items-center gap-1.5 px-2 py-1.5 rounded-lg border text-[11px] font-semibold transition-colors ${
                userMenuOpen
                  ? 'bg-brand-50 dark:bg-brand-900/40 border-brand-300 dark:border-brand-600 text-brand-800 dark:text-brand-200'
                  : 'bg-[var(--surface-tint)] border-[var(--surface-border)] text-slate-700 dark:text-slate-200 hover:border-brand-300'
              }`}
            >
              <UserCheck className="w-3.5 h-3.5 text-brand-600 shrink-0" />
              <span className="hidden sm:inline max-w-[90px] truncate">{currentUser.username}</span>
              <span className="hidden md:inline text-[10px] px-1 rounded bg-white dark:bg-slate-900 border border-[var(--surface-border)] font-mono">
                {currentUser.roles[0] || 'USER'}
              </span>
              <ChevronDown className="w-3 h-3 text-slate-400 shrink-0" />
            </button>

            {userMenuOpen && (
              <div
                role="menu"
                aria-label="Menú de usuario y administración"
                className="absolute right-0 top-full mt-1.5 w-64 rounded-xl border border-[var(--surface-border)] bg-white dark:bg-slate-900 shadow-xl p-2 space-y-1.5 z-50 text-xs"
              >
                <div className="px-2 py-1.5 rounded-lg bg-[var(--surface-tint)] border border-[var(--surface-border)]">
                  <div className="font-bold text-slate-900 dark:text-white truncate">
                    {currentUser.fullName}
                  </div>
                  <div className="text-[11px] text-slate-500 dark:text-slate-400 font-mono truncate">
                    @{currentUser.username} · {currentUser.roles.join(', ')}
                  </div>
                </div>

                <div className="space-y-0.5">
                  <button
                    type="button"
                    role="menuitem"
                    onClick={() => openSettingsSection('PROFILE')}
                    className="w-full flex items-center gap-2 px-2 py-1.5 rounded-lg text-left text-slate-700 dark:text-slate-200 hover:bg-[var(--surface-tint)] dark:hover:bg-slate-800 font-semibold"
                  >
                    <UserCheck className="w-3.5 h-3.5 text-brand-600 shrink-0" />
                    Mi Perfil y Contraseña
                  </button>
                  <button
                    type="button"
                    role="menuitem"
                    onClick={() => openSettingsSection('APPEARANCE')}
                    className="w-full flex items-center gap-2 px-2 py-1.5 rounded-lg text-left text-slate-700 dark:text-slate-200 hover:bg-[var(--surface-tint)] dark:hover:bg-slate-800 font-semibold"
                  >
                    <Palette className="w-3.5 h-3.5 text-brand-600 shrink-0" />
                    Apariencia y Tema
                  </button>
                  {canManageMasters && (
                    <button
                      type="button"
                      role="menuitem"
                      onClick={openCatalogMasters}
                      className="w-full flex items-center gap-2 px-2 py-1.5 rounded-lg text-left text-slate-700 dark:text-slate-200 hover:bg-[var(--surface-tint)] dark:hover:bg-slate-800 font-semibold"
                    >
                      <Database className="w-3.5 h-3.5 text-brand-600 shrink-0" />
                      Maestros Farmacéuticos
                    </button>
                  )}
                </div>

                {isAdmin && (
                  <div className="pt-1 border-t border-slate-200 dark:border-slate-800 space-y-0.5">
                    <div className="px-2 py-0.5 text-[10px] font-extrabold uppercase tracking-wider text-slate-400 flex items-center gap-1">
                      <Shield className="w-3 h-3" /> Administración Directa
                    </div>
                    <button
                      type="button"
                      role="menuitem"
                      onClick={() => openSettingsSection('COMPANY')}
                      className="w-full flex items-center gap-2 px-2 py-1.5 rounded-lg text-left text-slate-700 dark:text-slate-200 hover:bg-[var(--surface-tint)] dark:hover:bg-slate-800 font-semibold"
                    >
                      <Building2 className="w-3.5 h-3.5 text-brand-600 shrink-0" />
                      Datos de la Empresa
                    </button>
                    <button
                      type="button"
                      role="menuitem"
                      onClick={() => openSettingsSection('SUPPLIERS')}
                      className="w-full flex items-center gap-2 px-2 py-1.5 rounded-lg text-left text-slate-700 dark:text-slate-200 hover:bg-[var(--surface-tint)] dark:hover:bg-slate-800 font-semibold"
                    >
                      <Truck className="w-3.5 h-3.5 text-brand-600 shrink-0" />
                      Proveedores
                    </button>
                    <button
                      type="button"
                      role="menuitem"
                      onClick={() => openSettingsSection('REGISTERS')}
                      className="w-full flex items-center gap-2 px-2 py-1.5 rounded-lg text-left text-slate-700 dark:text-slate-200 hover:bg-[var(--surface-tint)] dark:hover:bg-slate-800 font-semibold"
                    >
                      <MonitorCog className="w-3.5 h-3.5 text-brand-600 shrink-0" />
                      Cajas y Series
                    </button>
                    <button
                      type="button"
                      role="menuitem"
                      onClick={() => openSettingsSection('USERS')}
                      className="w-full flex items-center gap-2 px-2 py-1.5 rounded-lg text-left text-slate-700 dark:text-slate-200 hover:bg-[var(--surface-tint)] dark:hover:bg-slate-800 font-semibold"
                    >
                      <Users className="w-3.5 h-3.5 text-brand-600 shrink-0" />
                      Usuarios y Roles
                    </button>
                    <button
                      type="button"
                      role="menuitem"
                      onClick={() => openSettingsSection('SUNAT')}
                      className="w-full flex items-center gap-2 px-2 py-1.5 rounded-lg text-left text-slate-700 dark:text-slate-200 hover:bg-[var(--surface-tint)] dark:hover:bg-slate-800 font-semibold"
                    >
                      <FileCheck2 className="w-3.5 h-3.5 text-brand-600 shrink-0" />
                      Facturación SUNAT & Cert.
                    </button>
                  </div>
                )}

                <div className="pt-1 border-t border-slate-200 dark:border-slate-800">
                  <button
                    type="button"
                    role="menuitem"
                    onClick={() => {
                      setUserMenuOpen(false);
                      logout();
                    }}
                    className="w-full flex items-center gap-2 px-2 py-1.5 rounded-lg text-left text-red-700 dark:text-red-300 hover:bg-red-50 dark:hover:bg-red-950/50 font-bold"
                  >
                    <LogOut className="w-3.5 h-3.5 shrink-0" />
                    Cerrar sesión
                  </button>
                </div>
              </div>
            )}
          </div>
        )}

        {/* Cerrar sesión siempre accesible */}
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
