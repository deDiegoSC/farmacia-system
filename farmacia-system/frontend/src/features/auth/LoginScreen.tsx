import React, { useEffect, useState } from 'react';
import { AlertCircle, KeyRound, Lock, ShieldCheck, UserCheck } from 'lucide-react';
import { useAppShared } from '../../core/context/AppSharedContext';

interface DemoAccount {
  id: number;
  username: string;
  full_name: string;
  roles: string;
}

const FALLBACK_ACCOUNTS: DemoAccount[] = [
  { id: 1, username: 'admin', full_name: 'Administrador General', roles: 'ADMIN' },
  { id: 2, username: 'qf', full_name: 'Q.F. Director Tecnico', roles: 'QF' },
  { id: 3, username: 'cajero1', full_name: 'Cajero Turno Manana', roles: 'CAJERO' },
  { id: 4, username: 'vendedor1', full_name: 'Vendedor Mostrador 01', roles: 'VENDEDOR' },
  { id: 5, username: 'almacen1', full_name: 'Almacenero Principal', roles: 'ALMACEN' },
];

export default function LoginScreen() {
  const { login } = useAppShared();
  const [username, setUsername] = useState(() => (import.meta.env.DEV ? 'admin' : ''));
  const [password, setPassword] = useState(() => (import.meta.env.DEV ? 'admin123' : ''));
  const [submitting, setSubmitting] = useState(false);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);
  const [demoAccounts, setDemoAccounts] = useState<DemoAccount[]>(() =>
    import.meta.env.DEV ? FALLBACK_ACCOUNTS : [],
  );

  useEffect(() => {
    fetch('/api/auth/demo-accounts')
      .then((res) => (res.ok ? res.json() : null))
      .then((data) => {
        if (Array.isArray(data) && data.length > 0) {
          setDemoAccounts(data);
        }
      })
      .catch(() => {
        // usar fallback local solo en desarrollo si backend aún no responde
      });
  }, []);

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setErrorMsg(null);
    setSubmitting(true);
    const err = await login(username, password);
    if (err) {
      setErrorMsg(err);
    }
    setSubmitting(false);
  };

  return (
    <div
      style={{ backgroundColor: 'var(--canvas-bg)' }}
      className="min-h-screen flex items-center justify-center p-4"
    >
      <div className="w-full max-w-md bg-white dark:bg-slate-900 border border-[var(--surface-border)] rounded-2xl shadow-sm overflow-hidden">
        {/* Cabecera clínica */}
        <div className="px-6 py-5 bg-[var(--surface-tint)] border-b border-[var(--surface-border)] flex items-center gap-3">
          <div className="h-10 w-10 rounded-xl bg-brand-600 flex items-center justify-center font-extrabold text-white text-sm shrink-0">
            SF
          </div>
          <div>
            <h1 className="text-base font-extrabold text-slate-900 dark:text-white tracking-tight">
              SOSFAR Clínico — Acceso al Sistema
            </h1>
            <p className="text-xs text-slate-500 dark:text-slate-400">
              Autenticación Argon2id + JWT con control RBAC por permiso
            </p>
          </div>
        </div>

        <form onSubmit={handleSubmit} className="p-6 space-y-4">
          {errorMsg && (
            <div
              role="alert"
              className="p-3 rounded-lg bg-red-50 dark:bg-red-950/70 border border-red-300 dark:border-red-800 text-xs font-semibold text-red-800 dark:text-red-200 flex items-center gap-2"
            >
              <AlertCircle className="w-4 h-4 shrink-0 text-red-600 dark:text-red-400" />
              <span>{errorMsg}</span>
            </div>
          )}

          <div>
            <label
              htmlFor="login-username"
              className="block text-xs font-bold text-slate-700 dark:text-slate-300 mb-1"
            >
              Usuario *
            </label>
            <div className="relative">
              <UserCheck className="w-4 h-4 text-slate-400 absolute left-3 top-1/2 -translate-y-1/2" />
              <input
                id="login-username"
                type="text"
                required
                autoFocus
                autoComplete="username"
                value={username}
                onChange={(e) => setUsername(e.target.value)}
                placeholder="Ej. admin, qf, cajero1, vendedor1"
                className="w-full bg-slate-50 dark:bg-slate-800 border border-slate-300 dark:border-slate-700 rounded-lg pl-9 pr-3 py-2 text-sm text-slate-900 dark:text-white focus:outline-none focus:ring-2 focus:ring-brand-600"
              />
            </div>
          </div>

          <div>
            <label
              htmlFor="login-password"
              className="block text-xs font-bold text-slate-700 dark:text-slate-300 mb-1"
            >
              Contraseña *
            </label>
            <div className="relative">
              <Lock className="w-4 h-4 text-slate-400 absolute left-3 top-1/2 -translate-y-1/2" />
              <input
                id="login-password"
                type="password"
                required
                autoComplete="current-password"
                value={password}
                onChange={(e) => setPassword(e.target.value)}
                placeholder="Ingrese su contraseña"
                className="w-full bg-slate-50 dark:bg-slate-800 border border-slate-300 dark:border-slate-700 rounded-lg pl-9 pr-3 py-2 text-sm text-slate-900 dark:text-white focus:outline-none focus:ring-2 focus:ring-brand-600"
              />
            </div>
          </div>

          <button
            type="submit"
            disabled={submitting}
            className="w-full py-2.5 px-4 rounded-lg bg-brand-700 hover:bg-brand-800 disabled:opacity-60 text-white text-sm font-bold flex items-center justify-center gap-2 shadow-sm transition-colors"
          >
            <ShieldCheck className="w-4 h-4" />
            {submitting ? 'Verificando credenciales...' : 'Iniciar Sesión'}
          </button>

          {/* Selector rápido por rol solo cuando hay cuentas demo disponibles (dev) */}
          {(import.meta.env.DEV || demoAccounts.length > 0) && demoAccounts.length > 0 && (
          <div className="pt-3 border-t border-slate-200 dark:border-slate-800">
            <div className="text-[11px] font-bold text-slate-500 dark:text-slate-400 flex items-center gap-1.5 mb-2">
              <KeyRound className="w-3.5 h-3.5 text-brand-700" />
              Cuentas Demo RBAC (Contraseña: <span className="font-mono">admin123</span>)
            </div>
            <div className="grid grid-cols-1 sm:grid-cols-2 gap-1.5">
              {demoAccounts.map((acc) => (
                <button
                  key={acc.username}
                  type="button"
                  onClick={() => {
                    setUsername(acc.username);
                    setPassword('admin123');
                    setErrorMsg(null);
                  }}
                  className={`px-2.5 py-1.5 rounded-lg border text-left text-xs transition-colors ${
                    username === acc.username
                      ? 'bg-brand-50 border-brand-500 text-brand-900 dark:bg-brand-950/60 dark:border-brand-500 dark:text-brand-100'
                      : 'bg-slate-50 hover:bg-slate-100 border-slate-200 text-slate-700 dark:bg-slate-800 dark:border-slate-700 dark:text-slate-300'
                  }`}
                >
                  <div className="font-bold font-mono flex items-center justify-between">
                    <span>{acc.username}</span>
                    <span className="text-[10px] px-1.5 py-0.5 rounded bg-white dark:bg-slate-900 border border-slate-200 dark:border-slate-700">
                      {acc.roles}
                    </span>
                  </div>
                  <div className="text-[10px] text-slate-500 dark:text-slate-400 truncate">
                    {acc.full_name}
                  </div>
                </button>
              ))}
            </div>
          </div>
          )}
        </form>
      </div>
    </div>
  );
}
