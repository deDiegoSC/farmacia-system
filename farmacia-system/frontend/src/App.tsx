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
        <div
          role="status"
          className={`shrink-0 px-4 py-1.5 text-xs font-semibold flex items-center justify-between border-b ${
            bannerMsg.type === 'ok'
              ? 'bg-emerald-50 text-emerald-900 border-emerald-300 dark:bg-emerald-950/90 dark:text-emerald-100 dark:border-emerald-800'
              : 'bg-red-50 text-red-900 border-red-300 dark:bg-red-950/90 dark:text-red-100 dark:border-red-800'
          }`}
        >
          <div className="flex items-center gap-2">
            {bannerMsg.type === 'ok' ? (
              <CheckCircle2 className="w-4 h-4 text-emerald-600 dark:text-emerald-400 shrink-0" />
            ) : (
              <AlertTriangle className="w-4 h-4 text-red-600 dark:text-red-400 shrink-0" />
            )}
            <span>{bannerMsg.text}</span>
          </div>
          <button
            type="button"
            onClick={clearBanner}
            className="text-xs underline opacity-75 hover:opacity-100"
          >
            Cerrar
          </button>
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
