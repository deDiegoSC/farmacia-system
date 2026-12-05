import React, { useEffect, useState } from 'react';
import { KeyRound, Loader2, Save, Search, ShieldCheck, UserCog } from 'lucide-react';
import { useAppShared } from '../../../core/context/AppSharedContext';
import { lookupDni } from '../../../core/utils/documentLookup';
import { parseJsonSafe } from '../../../core/utils/uuid';

export default function MyProfilePanel() {
  const { notify, refreshCurrentUser } = useAppShared();
  const [loading, setLoading] = useState(true);
  const [saving, setSaving] = useState(false);
  const [lookingUpDni, setLookingUpDni] = useState(false);

  const [username, setUsername] = useState('');
  const [fullName, setFullName] = useState('');
  const [dni, setDni] = useState('');
  const [email, setEmail] = useState('');
  const [roles, setRoles] = useState<string[]>([]);
  const [hasPin, setHasPin] = useState(false);

  const [currentPassword, setCurrentPassword] = useState('');
  const [newPassword, setNewPassword] = useState('');
  const [confirmPassword, setConfirmPassword] = useState('');

  useEffect(() => {
    let mounted = true;
    (async () => {
      try {
        const res = await fetch('/api/v1/auth/profile');
        if (!res.ok) {
          notify('err', 'No se pudo cargar su perfil de usuario.');
          return;
        }
        const data = await res.json();
        if (!mounted) return;
        setUsername(data.username || '');
        setFullName(data.full_name || '');
        setDni(data.dni || '');
        setEmail(data.email || '');
        setRoles(Array.isArray(data.roles) ? data.roles : []);
        setHasPin(Boolean(data.has_supervisor_pin));
      } catch {
        notify('err', 'Error de conexión al cargar perfil.');
      } finally {
        if (mounted) setLoading(false);
      }
    })();
    return () => {
      mounted = false;
    };
  }, [notify]);

  const handleLookupDni = async () => {
    const clean = dni.trim();
    if (!/^\d{8}$/.test(clean)) {
      notify('err', 'Ingrese un DNI válido de 8 dígitos.');
      return;
    }
    setLookingUpDni(true);
    try {
      const data = await lookupDni(clean);
      if (data.fullName) setFullName(data.fullName);
      notify('ok', `RENIEC: ${data.fullName}`);
    } catch (err: any) {
      notify('err', err?.message || 'No se pudo consultar el DNI.');
    } finally {
      setLookingUpDni(false);
    }
  };

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    const cleanNewPwd = newPassword.trim();
    if (cleanNewPwd) {
      if (!currentPassword) {
        notify('err', 'Ingrese su contraseña actual para cambiar la contraseña.');
        return;
      }
      if (cleanNewPwd.length < 6) {
        notify('err', 'La nueva contraseña debe tener al menos 6 caracteres.');
        return;
      }
      if (cleanNewPwd !== confirmPassword.trim()) {
        notify('err', 'La confirmación de la nueva contraseña no coincide.');
        return;
      }
    }

    setSaving(true);
    try {
      const res = await fetch('/api/v1/auth/profile', {
        method: 'PUT',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          username: username.trim().toLowerCase(),
          fullName: fullName.trim(),
          dni: dni.trim(),
          email: email.trim(),
          currentPassword: currentPassword || null,
          newPassword: cleanNewPwd || null,
        }),
      });
      const data = await parseJsonSafe(res);
      if (!res.ok) {
        notify('err', data.message || 'No se pudieron guardar los cambios del perfil.');
        return;
      }
      if (data.user) {
        refreshCurrentUser(data.user, data.accessToken);
      }
      setCurrentPassword('');
      setNewPassword('');
      setConfirmPassword('');
      notify(
        'ok',
        data.passwordChanged
          ? 'Perfil y contraseña actualizados correctamente.'
          : 'Perfil actualizado correctamente.',
      );
    } catch {
      notify('err', 'Error de conexión al guardar su perfil.');
    } finally {
      setSaving(false);
    }
  };

  if (loading) {
    return (
      <div className="rounded-xl border border-[var(--surface-border)] bg-white dark:bg-slate-900 p-6 text-xs text-slate-500">
        Cargando datos de perfil...
      </div>
    );
  }

  return (
    <div className="rounded-xl border border-[var(--surface-border)] bg-white dark:bg-slate-900 p-4 space-y-4 text-xs">
      <div className="flex flex-wrap items-center justify-between gap-2 pb-3 border-b border-[var(--surface-border)]">
        <div>
          <h3 className="text-sm font-extrabold text-slate-900 dark:text-white flex items-center gap-1.5">
            <UserCog className="w-4 h-4 text-brand-600" /> Mi Perfil y Seguridad de Cuenta
          </h3>
          <p className="text-[11px] text-slate-500 dark:text-slate-400 mt-0.5">
            Actualice sus datos personales, nombre de usuario y contraseña de acceso.
          </p>
        </div>
        <div className="flex flex-wrap items-center gap-1.5">
          {roles.map((r) => (
            <span
              key={r}
              className="px-2 py-0.5 rounded bg-brand-50 dark:bg-brand-950/60 text-brand-800 dark:text-brand-200 border border-brand-200 dark:border-brand-800 font-mono text-[10px] font-bold"
            >
              {r}
            </span>
          ))}
          {hasPin && (
            <span className="inline-flex items-center gap-1 px-2 py-0.5 rounded bg-emerald-50 dark:bg-emerald-950/60 text-emerald-700 dark:text-emerald-300 border border-emerald-200 dark:border-emerald-800 text-[10px] font-bold">
              <ShieldCheck className="w-3 h-3" /> PIN Supervisor Activo
            </span>
          )}
        </div>
      </div>

      <form onSubmit={handleSubmit} className="space-y-4">
        <div className="grid grid-cols-1 md:grid-cols-2 gap-3">
          <div>
            <label htmlFor="profile-username" className="block font-semibold mb-1">
              Nombre de Usuario (Login) *
            </label>
            <input
              id="profile-username"
              required
              minLength={3}
              maxLength={50}
              value={username}
              onChange={(e) => setUsername(e.target.value)}
              className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-3 py-1.5 font-mono"
            />
            <span className="text-[10px] text-slate-500">
              Minúsculas, números, punto (.), guion (-) o guion bajo (_).
            </span>
          </div>

          <div>
            <label htmlFor="profile-fullname" className="block font-semibold mb-1">
              Nombre Completo *
            </label>
            <input
              id="profile-fullname"
              required
              value={fullName}
              onChange={(e) => setFullName(e.target.value)}
              className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-3 py-1.5"
            />
          </div>

          <div>
            <label htmlFor="profile-dni" className="block font-semibold mb-1">
              DNI / Documento
            </label>
            <div className="flex gap-1.5">
              <input
                id="profile-dni"
                maxLength={8}
                placeholder="8 dígitos"
                value={dni}
                onChange={(e) => setDni(e.target.value.replace(/\D/g, ''))}
                className="w-full min-w-0 rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-3 py-1.5 font-mono"
              />
              <button
                type="button"
                onClick={handleLookupDni}
                disabled={lookingUpDni || dni.trim().length !== 8}
                title="Consultar datos en RENIEC"
                className="shrink-0 inline-flex items-center gap-1 rounded-lg border border-brand-300 bg-brand-50 hover:bg-brand-100 text-brand-800 dark:bg-brand-950/60 dark:border-brand-700 dark:text-brand-200 px-2.5 py-1.5 font-bold disabled:opacity-40"
              >
                {lookingUpDni ? <Loader2 className="w-3.5 h-3.5 animate-spin" /> : <Search className="w-3.5 h-3.5" />}
                <span>RENIEC</span>
              </button>
            </div>
          </div>

          <div>
            <label htmlFor="profile-email" className="block font-semibold mb-1">
              Correo Electrónico
            </label>
            <input
              id="profile-email"
              type="email"
              value={email}
              onChange={(e) => setEmail(e.target.value)}
              className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-3 py-1.5"
            />
          </div>
        </div>

        <div className="pt-3 border-t border-[var(--surface-border)] space-y-2.5">
          <div className="font-bold text-slate-800 dark:text-slate-200 flex items-center gap-1.5">
            <KeyRound className="w-4 h-4 text-brand-600" /> Cambiar Contraseña (opcional)
          </div>
          <div className="grid grid-cols-1 md:grid-cols-3 gap-3">
            <div>
              <label htmlFor="profile-cur-pwd" className="block font-semibold mb-1">
                Contraseña Actual
              </label>
              <input
                id="profile-cur-pwd"
                type="password"
                value={currentPassword}
                onChange={(e) => setCurrentPassword(e.target.value)}
                placeholder="Requerida solo si cambia clave"
                className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-3 py-1.5"
              />
            </div>
            <div>
              <label htmlFor="profile-new-pwd" className="block font-semibold mb-1">
                Nueva Contraseña
              </label>
              <input
                id="profile-new-pwd"
                type="password"
                minLength={6}
                value={newPassword}
                onChange={(e) => setNewPassword(e.target.value)}
                placeholder="Mín. 6 caracteres"
                className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-3 py-1.5"
              />
            </div>
            <div>
              <label htmlFor="profile-conf-pwd" className="block font-semibold mb-1">
                Confirmar Nueva Contraseña
              </label>
              <input
                id="profile-conf-pwd"
                type="password"
                value={confirmPassword}
                onChange={(e) => setConfirmPassword(e.target.value)}
                placeholder="Repita la nueva contraseña"
                className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-3 py-1.5"
              />
            </div>
          </div>
        </div>

        <div className="flex justify-end pt-2">
          <button
            type="submit"
            disabled={saving}
            className="inline-flex items-center gap-1.5 rounded-lg bg-brand-600 hover:bg-brand-700 text-white font-bold px-4 py-2 disabled:opacity-50"
          >
            <Save className="w-3.5 h-3.5" />
            {saving ? 'Guardando...' : 'Guardar Cambios'}
          </button>
        </div>
      </form>
    </div>
  );
}
