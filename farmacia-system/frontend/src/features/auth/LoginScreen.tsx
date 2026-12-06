import React, { useEffect, useState } from 'react';
import {
  AlertCircle,
  Eye,
  EyeOff,
  HeartPulse,
  KeyRound,
  Loader2,
  Lock,
  LogIn,
  ShieldCheck,
  User,
  Zap,
} from 'lucide-react';
import pharmacyLoginBg from '../../assets/pharmacy-login-bg.png';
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
  const [showPassword, setShowPassword] = useState(false);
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
    <div className="relative min-h-screen flex items-center justify-center p-4 overflow-hidden bg-emerald-950">
      {/* Fondo farmacéutico desenfocado */}
      <div
        aria-hidden="true"
        className="pointer-events-none absolute inset-0 bg-cover bg-center scale-105 blur-[5px] opacity-80"
        style={{ backgroundImage: `url(${pharmacyLoginBg})` }}
      />
      {/* Velo protector en tonos verde esmeralda */}
      <div
        aria-hidden="true"
        className="pointer-events-none absolute inset-0 bg-gradient-to-br from-emerald-950/75 via-teal-900/60 to-slate-950/75"
      />

      {/* Tarjeta central elegante */}
      <div className="relative z-10 w-full max-w-[430px] rounded-3xl bg-white/95 dark:bg-slate-900/95 backdrop-blur-md border border-white/60 dark:border-emerald-800/40 shadow-2xl shadow-emerald-950/35 overflow-hidden">
        {/* Franja superior degradada */}
        <div className="h-1.5 bg-gradient-to-r from-emerald-400 via-emerald-600 to-teal-600" />

        {/* Cabecera e identidad visual con cruz médica */}
        <div className="px-7 pt-7 pb-5 text-center border-b border-emerald-100/80 dark:border-slate-800 bg-gradient-to-b from-emerald-50/70 to-transparent dark:from-emerald-950/30">
          <div
            aria-hidden="true"
            className="mx-auto mb-3.5 h-14 w-14 rounded-2xl bg-gradient-to-br from-emerald-500 to-teal-700 flex items-center justify-center shadow-lg shadow-emerald-700/30 ring-4 ring-emerald-500/15"
          >
            <svg
              viewBox="0 0 24 24"
              className="w-7 h-7 text-white"
              fill="currentColor"
              aria-hidden="true"
            >
              <path d="M9.5 3.5a1 1 0 0 1 1-1h3a1 1 0 0 1 1 1V9.5H20.5a1 1 0 0 1 1 1v3a1 1 0 0 1-1 1H14.5V20.5a1 1 0 0 1-1 1h-3a1 1 0 0 1-1-1V14.5H3.5a1 1 0 0 1-1-1v-3a1 1 0 0 1 1-1H9.5V3.5Z" />
            </svg>
          </div>

          <div className="inline-flex items-center justify-center gap-2">
            <h1 className="text-xl font-extrabold tracking-tight text-slate-900 dark:text-white">
              SOSFAR
            </h1>
            <span className="px-2 py-0.5 rounded-full text-[11px] font-bold bg-emerald-100 text-emerald-800 dark:bg-emerald-900/60 dark:text-emerald-200 border border-emerald-200 dark:border-emerald-700">
              Clínico
            </span>
          </div>
          <p className="mt-1 text-xs font-medium text-slate-500 dark:text-slate-400">
            Ingrese sus credenciales para iniciar turno
          </p>
        </div>

        {/* Formulario de acceso */}
        <form onSubmit={handleSubmit} className="px-7 py-6 space-y-4">
          {errorMsg && (
            <div
              role="alert"
              className="p-3 rounded-xl bg-red-50 dark:bg-red-950/70 border border-red-300 dark:border-red-800 text-xs font-semibold text-red-800 dark:text-red-200 flex items-center gap-2"
            >
              <AlertCircle className="w-4 h-4 shrink-0 text-red-600 dark:text-red-400" aria-hidden="true" />
              <span>{errorMsg}</span>
            </div>
          )}

          <div>
            <label
              htmlFor="login-username"
              className="block text-xs font-bold text-slate-700 dark:text-slate-300 mb-1.5"
            >
              Usuario
            </label>
            <div className="relative">
              <User
                className="w-4 h-4 text-emerald-600 dark:text-emerald-400 absolute left-3.5 top-1/2 -translate-y-1/2 pointer-events-none"
                aria-hidden="true"
              />
              <input
                id="login-username"
                type="text"
                required
                autoFocus
                autoComplete="username"
                value={username}
                onChange={(e) => setUsername(e.target.value)}
                placeholder="Ej. admin, qf, cajero1"
                className="w-full bg-slate-50/90 dark:bg-slate-800/90 border border-slate-300 dark:border-slate-700 rounded-xl pl-10 pr-3.5 py-2.5 text-sm text-slate-900 dark:text-white placeholder:text-slate-400 focus:outline-none focus:bg-white dark:focus:bg-slate-800 focus:border-emerald-600 focus:ring-2 focus:ring-emerald-500/25 transition-colors"
              />
            </div>
          </div>

          <div>
            <label
              htmlFor="login-password"
              className="block text-xs font-bold text-slate-700 dark:text-slate-300 mb-1.5"
            >
              Contraseña
            </label>
            <div className="relative">
              <Lock
                className="w-4 h-4 text-emerald-600 dark:text-emerald-400 absolute left-3.5 top-1/2 -translate-y-1/2 pointer-events-none"
                aria-hidden="true"
              />
              <input
                id="login-password"
                type={showPassword ? 'text' : 'password'}
                required
                autoComplete="current-password"
                value={password}
                onChange={(e) => setPassword(e.target.value)}
                placeholder="Ingrese su contraseña"
                className="w-full bg-slate-50/90 dark:bg-slate-800/90 border border-slate-300 dark:border-slate-700 rounded-xl pl-10 pr-10 py-2.5 text-sm text-slate-900 dark:text-white placeholder:text-slate-400 focus:outline-none focus:bg-white dark:focus:bg-slate-800 focus:border-emerald-600 focus:ring-2 focus:ring-emerald-500/25 transition-colors"
              />
              <button
                type="button"
                onClick={() => setShowPassword((prev) => !prev)}
                aria-label={showPassword ? 'Ocultar contraseña' : 'Mostrar contraseña'}
                title={showPassword ? 'Ocultar contraseña' : 'Mostrar contraseña'}
                className="absolute right-2.5 top-1/2 -translate-y-1/2 p-1.5 rounded-lg text-slate-500 hover:text-emerald-700 hover:bg-emerald-50 dark:text-slate-400 dark:hover:text-emerald-300 dark:hover:bg-slate-700 transition-colors"
              >
                {showPassword ? (
                  <EyeOff className="w-4 h-4" aria-hidden="true" />
                ) : (
                  <Eye className="w-4 h-4" aria-hidden="true" />
                )}
              </button>
            </div>
          </div>

          <button
            type="submit"
            disabled={submitting}
            className="w-full py-2.5 px-4 rounded-xl bg-gradient-to-r from-emerald-600 via-emerald-500 to-teal-600 hover:from-emerald-700 hover:via-emerald-600 hover:to-teal-700 disabled:opacity-60 text-white text-sm font-bold flex items-center justify-center gap-2 shadow-lg shadow-emerald-600/25 transition-all"
          >
            {submitting ? (
              <Loader2 className="w-4 h-4 animate-spin" aria-hidden="true" />
            ) : (
              <LogIn className="w-4 h-4" aria-hidden="true" />
            )}
            <span>{submitting ? 'Verificando credenciales...' : 'Iniciar Sesión'}</span>
          </button>

          {/* Selector rápido por rol solo cuando hay cuentas demo disponibles (dev) */}
          {(import.meta.env.DEV || demoAccounts.length > 0) && demoAccounts.length > 0 && (
            <div className="pt-3 border-t border-slate-200 dark:border-slate-800">
              <div className="text-[11px] font-bold text-slate-500 dark:text-slate-400 flex items-center gap-1.5 mb-2">
                <KeyRound className="w-3.5 h-3.5 text-emerald-700 dark:text-emerald-400" aria-hidden="true" />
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
                    className={`px-2.5 py-1.5 rounded-xl border text-left text-xs transition-colors ${
                      username === acc.username
                        ? 'bg-emerald-50 border-emerald-500 text-emerald-950 dark:bg-emerald-950/60 dark:border-emerald-500 dark:text-emerald-100'
                        : 'bg-slate-50 hover:bg-emerald-50/50 border-slate-200 text-slate-700 dark:bg-slate-800 dark:border-slate-700 dark:text-slate-300'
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

        {/* Información inferior de confianza */}
        <div className="grid grid-cols-3 gap-2 px-5 py-3.5 bg-emerald-50/85 dark:bg-slate-800/80 border-t border-emerald-100 dark:border-slate-800 text-center">
          <div className="flex flex-col items-center gap-1">
            <ShieldCheck className="w-4 h-4 text-emerald-700 dark:text-emerald-400" aria-hidden="true" />
            <span className="text-[11px] font-semibold text-slate-700 dark:text-slate-200 leading-tight">
              Sistema seguro
            </span>
          </div>
          <div className="flex flex-col items-center gap-1">
            <Zap className="w-4 h-4 text-emerald-700 dark:text-emerald-400" aria-hidden="true" />
            <span className="text-[11px] font-semibold text-slate-700 dark:text-slate-200 leading-tight">
              Acceso rápido
            </span>
          </div>
          <div className="flex flex-col items-center gap-1">
            <HeartPulse className="w-4 h-4 text-emerald-700 dark:text-emerald-400" aria-hidden="true" />
            <span className="text-[11px] font-semibold text-slate-700 dark:text-slate-200 leading-tight">
              Mejor atención
            </span>
          </div>
        </div>
      </div>
    </div>
  );
}
