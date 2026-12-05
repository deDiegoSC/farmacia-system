import React from 'react';
import { AlertTriangle, CheckCircle2 } from 'lucide-react';
import { AppSharedProvider, useAppShared } from './core/context/AppSharedContext';
import MdiMinimizedDock from './core/mdi/MdiMinimizedDock';
import MdiTabBar from './core/mdi/MdiTabBar';
import MdiTopBar from './core/mdi/MdiTopBar';
import MdiWorkspace from './core/mdi/MdiWorkspace';
import UnsavedChangesModal from './core/mdi/UnsavedChangesModal';
import { WindowManagerProvider } from './core/mdi/WindowManagerContext';
import LoginScreen from './features/auth/LoginScreen';

function MdiShell() {
  const { bannerMsg, clearBanner } = useAppShared();

  return (
    <div className="h-screen overflow-hidden flex flex-col bg-slate-50 text-slate-900 dark:bg-slate-900 dark:text-slate-100">
      <MdiTopBar />
      <MdiTabBar />

      {bannerMsg && (
        <div className="fixed top-14 right-4 z-50 max-w-md pointer-events-none">
          <div
            role={bannerMsg.type === 'err' ? 'alert' : 'status'}
            aria-live={bannerMsg.type === 'err' ? 'assertive' : 'polite'}
            className={`pointer-events-auto px-3.5 py-2.5 rounded-xl shadow-lg text-xs font-semibold flex items-center justify-between gap-3 border ${
              bannerMsg.type === 'ok'
                ? 'bg-emerald-50 text-emerald-900 border-emerald-300 dark:bg-emerald-950/95 dark:text-emerald-100 dark:border-emerald-700'
                : 'bg-red-50 text-red-900 border-red-300 dark:bg-red-950/95 dark:text-red-100 dark:border-red-700'
            }`}
          >
            <div className="flex items-center gap-2">
              {bannerMsg.type === 'ok' ? (
                <CheckCircle2 className="w-4 h-4 text-emerald-600 dark:text-emerald-400 shrink-0" aria-hidden="true" />
              ) : (
                <AlertTriangle className="w-4 h-4 text-red-600 dark:text-red-400 shrink-0" aria-hidden="true" />
              )}
              <span>{bannerMsg.text}</span>
            </div>
            <button
              type="button"
              onClick={clearBanner}
              aria-label="Cerrar notificación"
              className="text-xs underline opacity-75 hover:opacity-100 shrink-0"
            >
              Cerrar
            </button>
          </div>
        </div>
      )}

      <MdiWorkspace />
      <MdiMinimizedDock />
      <UnsavedChangesModal />
    </div>
  );
}

function AuthGate() {
  const { authReady, isAuthenticated, currentUser } = useAppShared();

  if (!authReady) {
    return (
      <div className="min-h-screen flex items-center justify-center bg-slate-50 dark:bg-slate-950 text-xs font-semibold text-slate-600 dark:text-slate-300">
        Verificando sesión...
      </div>
    );
  }

  if (!isAuthenticated) {
    return <LoginScreen />;
  }

  return (
    <WindowManagerProvider key={currentUser?.username || 'anon'}>
      <MdiShell />
    </WindowManagerProvider>
  );
}

export default function App() {
  return (
    <AppSharedProvider>
      <AuthGate />
    </AppSharedProvider>
  );
}
