import React, { createContext, useCallback, useContext, useEffect, useRef, useState } from 'react';
import {
  AuthUser,
  clearStoredAuth,
  getStoredAuth,
  installAuthFetchInterceptor,
  setStoredAuth,
} from '../auth/authClient';
import {
  enqueueOfflineOperation,
  flushOfflineQueue,
  getOfflineQueue,
  OfflineQueuedOp,
} from '../offline/offlineQueue';
import {
  applyAppearanceToDocument,
  DEFAULT_APPEARANCE,
  loadUserAppearance,
  saveUserAppearance,
  UserAppearance,
} from '../theme/userAppearance';
import { MastersData } from '../../types/pharmacy';

interface BannerMessage {
  type: 'ok' | 'err';
  text: string;
}

interface AppSharedContextValue {
  warehouseId: number;
  setWarehouseId: (id: number) => void;
  darkMode: boolean;
  setDarkMode: (dark: boolean) => void;
  appearance: UserAppearance;
  updateAppearance: (patch: Partial<UserAppearance>) => void;
  resetAppearance: () => void;
  masters: MastersData;
  refreshMasters: () => Promise<void>;
  customers: any[];
  refreshCustomers: () => Promise<void>;
  activeCashSession: any | null;
  hasOpenCashSession: boolean;
  refreshCashSession: () => Promise<void>;
  activeOperator: string;
  setActiveOperator: (op: string) => void;
  currentUser: AuthUser | null;
  isAuthenticated: boolean;
  authReady: boolean;
  hasPermission: (perm: string) => boolean;
  hasAnyPermission: (perms?: string[]) => boolean;
  login: (username: string, password: string) => Promise<string | null>;
  logout: () => Promise<void>;
  refreshCurrentUser: (user: AuthUser, accessToken?: string) => void;
  dataVersion: number;
  broadcastDataChange: () => void;
  bannerMsg: BannerMessage | null;
  notify: (type: 'ok' | 'err', text: string) => void;
  clearBanner: () => void;
  isOnline: boolean;
  offlineQueueCount: number;
  syncOfflineQueue: () => Promise<void>;
  queueOfflineOp: (op: Omit<OfflineQueuedOp, 'createdAt' | 'retries'>) => void;
}

const AppSharedContext = createContext<AppSharedContextValue | null>(null);

installAuthFetchInterceptor();

export function AppSharedProvider({ children }: { children: React.ReactNode }) {
  const [warehouseId, setWarehouseId] = useState<number>(1);
  const [currentUser, setCurrentUser] = useState<AuthUser | null>(() => getStoredAuth()?.user ?? null);
  const [appearance, setAppearance] = useState<UserAppearance>(() => {
    const uname = getStoredAuth()?.user?.username;
    return uname ? loadUserAppearance(uname) : { ...DEFAULT_APPEARANCE };
  });
  const [authReady, setAuthReady] = useState<boolean>(false);
  const [masters, setMasters] = useState<MastersData>({
    warehouses: [],
    laboratories: [],
    activeIngredients: [],
    therapeuticActions: [],
    pharmaceuticalForms: [],
    units: [],
    suppliers: [],
    doctors: [],
  });
  const [customers, setCustomers] = useState<any[]>([]);
  const [activeCashSession, setActiveCashSession] = useState<any | null>(null);
  const [hasOpenCashSession, setHasOpenCashSession] = useState<boolean>(false);
  const [activeOperator, setActiveOperator] = useState<string>('Sin sesión');
  const [dataVersion, setDataVersion] = useState<number>(0);
  const [bannerMsg, setBannerMsg] = useState<BannerMessage | null>(null);
  const [isOnline, setIsOnline] = useState<boolean>(() =>
    typeof navigator !== 'undefined' ? navigator.onLine : true,
  );
  const [offlineQueueCount, setOfflineQueueCount] = useState<number>(() => getOfflineQueue().length);
  const savePrefsTimerRef = useRef<number | null>(null);

  const isAuthenticated = Boolean(currentUser);
  const darkMode = Boolean(appearance.darkMode);

  // Aplicar tema y modo día/noche al DOM (100% derivado de la apariencia del usuario activo)
  useEffect(() => {
    const root = document.documentElement;
    if (darkMode) {
      root.classList.add('dark');
    } else {
      root.classList.remove('dark');
    }
    applyAppearanceToDocument(appearance, darkMode);
  }, [darkMode, appearance]);

  // Al cambiar de usuario: aislar completamente sus preferencias (cargar caché local + sincronizar de BD)
  useEffect(() => {
    if (savePrefsTimerRef.current) {
      window.clearTimeout(savePrefsTimerRef.current);
      savePrefsTimerRef.current = null;
    }

    if (!currentUser) {
      setActiveOperator('Sin sesión');
      setAppearance({ ...DEFAULT_APPEARANCE });
      return;
    }

    const uname = currentUser.username;
    setActiveOperator(`${uname} (${currentUser.fullName})`);
    const localCached = loadUserAppearance(uname);
    setAppearance(localCached);

    let cancelled = false;
    fetch('/api/auth/preferences')
      .then(async (res) => {
        if (!res.ok || cancelled) return;
        const remote = await res.json();
        if (cancelled) return;
        if (remote && typeof remote === 'object' && Object.keys(remote).length > 0) {
          const merged: UserAppearance = { ...DEFAULT_APPEARANCE, ...remote };
          setAppearance(merged);
          saveUserAppearance(uname, merged);
        }
      })
      .catch(() => {
        // mantener caché local por usuario si hay fallo temporal de red
      });

    return () => {
      cancelled = true;
    };
  }, [currentUser]);

  // Validar sesión guardada al iniciar la aplicación
  useEffect(() => {
    installAuthFetchInterceptor();
    const stored = getStoredAuth();
    if (!stored) {
      setCurrentUser(null);
      setAuthReady(true);
      return;
    }

    fetch('/api/auth/me')
      .then(async (res) => {
        if (!res.ok) {
          clearStoredAuth();
          setCurrentUser(null);
          return;
        }
        const freshUser: AuthUser = await res.json();
        const updated = getStoredAuth();
        if (updated) {
          setStoredAuth({ ...updated, user: freshUser });
        }
        setCurrentUser(freshUser);
      })
      .catch(() => {
        clearStoredAuth();
        setCurrentUser(null);
      })
      .finally(() => setAuthReady(true));
  }, []);

  useEffect(() => {
    const onExpired = () => {
      clearStoredAuth();
      setCurrentUser(null);
      setAppearance({ ...DEFAULT_APPEARANCE });
      setBannerMsg({ type: 'err', text: 'Su sesión ha expirado. Inicie sesión nuevamente.' });
    };
    window.addEventListener('sosfar:auth-expired', onExpired);
    return () => window.removeEventListener('sosfar:auth-expired', onExpired);
  }, []);

  const persistRemotePreferences = useCallback((next: UserAppearance) => {
    if (savePrefsTimerRef.current) {
      window.clearTimeout(savePrefsTimerRef.current);
    }
    savePrefsTimerRef.current = window.setTimeout(() => {
      fetch('/api/auth/preferences', {
        method: 'PUT',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(next),
      }).catch(() => {
        // caché local ya quedó guardada
      });
    }, 350);
  }, []);

  const updateAppearance = useCallback(
    (patch: Partial<UserAppearance>) => {
      if (!currentUser) return;
      const uname = currentUser.username;
      setAppearance((prev) => {
        const next: UserAppearance = { ...prev, ...patch };
        const savedLocal = saveUserAppearance(uname, next);
        if (!savedLocal) {
          setBannerMsg({
            type: 'err',
            text: 'No se pudo guardar la imagen en caché local (tamaño excedido). Pruebe una imagen más liviana o una URL.',
          });
        }
        persistRemotePreferences(next);
        return next;
      });
    },
    [currentUser, persistRemotePreferences],
  );

  const setDarkMode = useCallback(
    (dark: boolean) => {
      updateAppearance({ darkMode: dark });
    },
    [updateAppearance],
  );

  const resetAppearance = useCallback(() => {
    if (!currentUser) return;
    const fresh: UserAppearance = { ...DEFAULT_APPEARANCE };
    setAppearance(fresh);
    saveUserAppearance(currentUser.username, fresh);
    persistRemotePreferences(fresh);
    setBannerMsg({
      type: 'ok',
      text: `Apariencia de @${currentUser.username} restablecida al estilo Verde Botica.`,
    });
  }, [currentUser, persistRemotePreferences]);

  const login = useCallback(async (username: string, password: string): Promise<string | null> => {
    try {
      const res = await fetch('/api/auth/login', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ username: username.trim(), password }),
      });
      const data = await res.json();
      if (!res.ok) {
        return data.message || 'Credenciales inválidas.';
      }
      setStoredAuth({
        accessToken: data.accessToken,
        refreshToken: data.refreshToken,
        user: data.user,
      });
      setCurrentUser(data.user);
      setDataVersion((v) => v + 1);
      return null;
    } catch {
      return 'No se pudo conectar con el servidor de autenticación.';
    }
  }, []);

  const logout = useCallback(async () => {
    const stored = getStoredAuth();
    try {
      if (stored?.refreshToken) {
        await fetch('/api/auth/logout', {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({ refreshToken: stored.refreshToken }),
        });
      }
    } catch {
      // ignorar error de red al cerrar sesión
    } finally {
      clearStoredAuth();
      setCurrentUser(null);
      setAppearance({ ...DEFAULT_APPEARANCE });
      setCustomers([]);
      setActiveCashSession(null);
      setHasOpenCashSession(false);
    }
  }, []);

  const refreshCurrentUser = useCallback((user: AuthUser, accessToken?: string) => {
    const stored = getStoredAuth();
    if (stored) {
      setStoredAuth({
        ...stored,
        accessToken: accessToken || stored.accessToken,
        user,
      });
    }
    setCurrentUser(user);
  }, []);

  const hasPermission = useCallback(
    (perm: string): boolean => {
      if (!currentUser?.permissions) return false;
      return currentUser.permissions.includes(perm);
    },
    [currentUser],
  );

  const hasAnyPermission = useCallback(
    (perms?: string[]): boolean => {
      if (!perms || perms.length === 0) return true;
      if (!currentUser?.permissions) return false;
      return perms.some((p) => currentUser.permissions.includes(p));
    },
    [currentUser],
  );

  const refreshCustomers = useCallback(async () => {
    if (!isAuthenticated) return;
    try {
      const res = await fetch('/api/customers');
      if (res.ok) {
        setCustomers(await res.json());
      }
    } catch {
      // ignore network error until module retries
    }
  }, [isAuthenticated]);

  const refreshCashSession = useCallback(async () => {
    if (!isAuthenticated) return;
    try {
      const res = await fetch('/api/cash-sessions/active');
      if (res.ok) {
        const data = await res.json();
        setHasOpenCashSession(Boolean(data.hasOpenSession));
        setActiveCashSession(data.hasOpenSession ? data.session : null);
      }
    } catch {
      // ignore
    }
  }, [isAuthenticated]);

  const loadMasters = useCallback(async () => {
    if (!isAuthenticated) return;
    try {
      const res = await fetch('/api/catalog/masters');
      if (res.ok) {
        setMasters(await res.json());
      }
    } catch {
      // ignore network error
    }
  }, [isAuthenticated]);

  useEffect(() => {
    if (!isAuthenticated) return;
    loadMasters();
  }, [isAuthenticated, loadMasters]);

  useEffect(() => {
    if (!isAuthenticated) return;
    refreshCustomers();
    refreshCashSession();
  }, [isAuthenticated, refreshCustomers, refreshCashSession, warehouseId]);

  const broadcastDataChange = useCallback(() => {
    setDataVersion((v) => v + 1);
    loadMasters();
    refreshCustomers();
    refreshCashSession();
  }, [loadMasters, refreshCustomers, refreshCashSession]);

  const notify = useCallback((type: 'ok' | 'err', text: string) => {
    setBannerMsg({ type, text });
  }, []);

  const clearBanner = useCallback(() => {
    setBannerMsg(null);
  }, []);

  const syncOfflineQueue = useCallback(async () => {
    const res = await flushOfflineQueue();
    setOfflineQueueCount(res.remaining);
    if (res.synced > 0) {
      broadcastDataChange();
      notify('ok', `Sincronizadas ${res.synced} operación(es) pendientes offline.`);
    } else if (res.failed > 0 && res.remaining === 0) {
      notify('err', `${res.failed} operación(es) en cola fueron rechazadas por el servidor.`);
    }
  }, [broadcastDataChange, notify]);

  const queueOfflineOp = useCallback(
    (op: Omit<OfflineQueuedOp, 'createdAt' | 'retries'>) => {
      const next = enqueueOfflineOperation(op);
      setOfflineQueueCount(next.length);
    },
    [],
  );

  useEffect(() => {
    const handleOnline = () => {
      setIsOnline(true);
      if (getOfflineQueue().length > 0) {
        syncOfflineQueue();
      }
    };
    const handleOffline = () => setIsOnline(false);
    window.addEventListener('online', handleOnline);
    window.addEventListener('offline', handleOffline);
    return () => {
      window.removeEventListener('online', handleOnline);
      window.removeEventListener('offline', handleOffline);
    };
  }, [syncOfflineQueue]);

  useEffect(() => {
    if (!bannerMsg || bannerMsg.type === 'err') return;
    const timer = window.setTimeout(() => setBannerMsg(null), 5000);
    return () => window.clearTimeout(timer);
  }, [bannerMsg]);

  return (
    <AppSharedContext.Provider
      value={{
        warehouseId,
        setWarehouseId,
        darkMode,
        setDarkMode,
        appearance,
        updateAppearance,
        resetAppearance,
        masters,
        refreshMasters: loadMasters,
        customers,
        refreshCustomers,
        activeCashSession,
        hasOpenCashSession,
        refreshCashSession,
        activeOperator,
        setActiveOperator,
        currentUser,
        isAuthenticated,
        authReady,
        hasPermission,
        hasAnyPermission,
        login,
        logout,
        refreshCurrentUser,
        dataVersion,
        broadcastDataChange,
        bannerMsg,
        notify,
        clearBanner,
        isOnline,
        offlineQueueCount,
        syncOfflineQueue,
        queueOfflineOp,
      }}
    >
      {children}
    </AppSharedContext.Provider>
  );
}

export function useAppShared(): AppSharedContextValue {
  const ctx = useContext(AppSharedContext);
  if (!ctx) {
    throw new Error('useAppShared debe usarse dentro de AppSharedProvider');
  }
  return ctx;
}
