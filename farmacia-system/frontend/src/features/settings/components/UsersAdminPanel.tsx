import React, { useCallback, useEffect, useState } from 'react';
import { Edit3, Loader2, Plus, Search, Shield, Unlock } from 'lucide-react';
import { Modal, StatusBadge } from '../../../components/ui/DesignSystem';
import { useAppShared } from '../../../core/context/AppSharedContext';
import { lookupDni, suggestUsernameFromFullName } from '../../../core/utils/documentLookup';
import { parseJsonSafe } from '../../../core/utils/uuid';

export default function UsersAdminPanel() {
  const { notify, currentUser, refreshCurrentUser } = useAppShared();
  const [users, setUsers] = useState<any[]>([]);
  const [roles, setRoles] = useState<any[]>([]);
  const [modalOpen, setModalOpen] = useState<boolean>(false);
  const [editing, setEditing] = useState<any | null>(null);
  const [saving, setSaving] = useState<boolean>(false);
  const [lookingUpDni, setLookingUpDni] = useState<boolean>(false);

  const [form, setForm] = useState({
    username: '',
    fullName: '',
    dni: '',
    email: '',
    password: '',
    supervisorPin: '',
    isActive: true,
    unlockAccount: false,
    selectedRoles: ['VENDEDOR'] as string[],
  });

  const loadAll = useCallback(async () => {
    try {
      const [uRes, rRes] = await Promise.all([fetch('/api/v1/users'), fetch('/api/v1/admin/roles')]);
      if (uRes.ok) setUsers(await uRes.json());
      if (rRes.ok) setRoles(await rRes.json());
    } catch {
      notify('err', 'Error al cargar usuarios y roles.');
    }
  }, [notify]);

  useEffect(() => {
    loadAll();
  }, [loadAll]);

  const openNew = () => {
    setEditing(null);
    setForm({
      username: '',
      fullName: '',
      dni: '',
      email: '',
      password: '',
      supervisorPin: '',
      isActive: true,
      unlockAccount: false,
      selectedRoles: ['VENDEDOR'],
    });
    setModalOpen(true);
  };

  const openEdit = (u: any) => {
    setEditing(u);
    const parsedRoles = String(u.roles || '')
      .split(',')
      .map((s) => s.trim())
      .filter(Boolean);
    setForm({
      username: u.username || '',
      fullName: u.full_name || '',
      dni: u.dni || '',
      email: u.email || '',
      password: '',
      supervisorPin: '',
      isActive: Boolean(u.is_active),
      unlockAccount: false,
      selectedRoles: parsedRoles.length > 0 ? parsedRoles : ['VENDEDOR'],
    });
    setModalOpen(true);
  };

  const toggleRole = (code: string) => {
    setForm((prev) => ({
      ...prev,
      selectedRoles: prev.selectedRoles.includes(code)
        ? prev.selectedRoles.filter((r) => r !== code)
        : [...prev.selectedRoles, code],
    }));
  };

  const handleLookupDni = async () => {
    const clean = form.dni.trim();
    if (!/^\d{8}$/.test(clean)) {
      notify('err', 'Ingrese un DNI válido de 8 dígitos para consultar en RENIEC.');
      return;
    }
    setLookingUpDni(true);
    try {
      const data = await lookupDni(clean);
      setForm((prev) => ({
        ...prev,
        fullName: data.fullName || prev.fullName,
        username:
          !editing && !prev.username.trim() && data.fullName
            ? suggestUsernameFromFullName(data.fullName)
            : prev.username,
      }));
      notify('ok', `RENIEC: ${data.fullName}`);
    } catch (err: any) {
      notify('err', err?.message || 'No se pudo consultar el DNI en RENIEC.');
    } finally {
      setLookingUpDni(false);
    }
  };

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (form.selectedRoles.length === 0) {
      notify('err', 'Seleccione al menos un rol.');
      return;
    }
    setSaving(true);
    try {
      const url = editing ? `/api/v1/admin/users/${editing.id}` : '/api/v1/admin/users';
      const method = editing ? 'PUT' : 'POST';
      const payload = editing
        ? {
            username: form.username.trim().toLowerCase(),
            fullName: form.fullName,
            dni: form.dni,
            email: form.email,
            isActive: form.isActive,
            newPassword: form.password.trim() || null,
            newSupervisorPin: form.supervisorPin.trim() || null,
            unlockAccount: form.unlockAccount,
            roles: form.selectedRoles,
          }
        : {
            username: form.username.trim().toLowerCase(),
            fullName: form.fullName,
            dni: form.dni,
            email: form.email,
            password: form.password,
            supervisorPin: form.supervisorPin.trim() || null,
            roles: form.selectedRoles,
          };

      const res = await fetch(url, {
        method,
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(payload),
      });
      const data = await parseJsonSafe(res);
      if (!res.ok) {
        notify('err', data.message || 'No se pudo guardar usuario.');
        return;
      }
      if (editing && currentUser && Number(editing.id) === Number(currentUser.id)) {
        const meRes = await fetch('/api/v1/auth/me');
        if (meRes.ok) {
          refreshCurrentUser(await meRes.json());
        }
      }
      notify('ok', editing ? `Usuario ${form.username} actualizado.` : `Usuario ${form.username} creado.`);
      setModalOpen(false);
      loadAll();
    } catch {
      notify('err', 'Error de conexión al guardar usuario.');
    } finally {
      setSaving(false);
    }
  };

  return (
    <div className="rounded-xl border border-[var(--surface-border)] bg-white dark:bg-slate-900 p-4 space-y-3 text-xs">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h3 className="text-sm font-extrabold text-slate-900 dark:text-white flex items-center gap-1.5">
          <Shield className="w-4 h-4 text-brand-600" /> Administración de Usuarios, Roles y Desbloqueos
        </h3>
        <button
          type="button"
          onClick={openNew}
          className="inline-flex items-center gap-1 rounded-lg bg-brand-600 hover:bg-brand-700 text-white font-bold px-3 py-1.5"
        >
          <Plus className="w-3.5 h-3.5" aria-hidden="true" /> Nuevo Usuario
        </button>
      </div>

      <div className="overflow-x-auto">
        <table className="w-full text-left border-collapse">
          <thead className="bg-slate-50 dark:bg-slate-800/70 text-slate-500">
            <tr>
              <th className="py-2 px-2">Usuario</th>
              <th className="py-2 px-2">Nombre Completo</th>
              <th className="py-2 px-2">DNI</th>
              <th className="py-2 px-2">Roles</th>
              <th className="py-2 px-2 text-center">Estado</th>
              <th className="py-2 px-2 text-right">Acción</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-200 dark:divide-slate-800">
            {users.map((u) => (
              <tr key={u.id}>
                <td className="py-2 px-2 font-mono font-bold">{u.username}</td>
                <td className="py-2 px-2 font-semibold text-slate-900 dark:text-white">{u.full_name}</td>
                <td className="py-2 px-2 font-mono">{u.dni || '—'}</td>
                <td className="py-2 px-2">
                  <span className="px-2 py-0.5 rounded bg-brand-50 dark:bg-brand-950/50 text-brand-800 dark:text-brand-200 font-mono text-[10px] font-bold">
                    {u.roles || 'SIN ROL'}
                  </span>
                </td>
                <td className="py-2 px-2 text-center">
                  <StatusBadge status={u.is_active ? 'ACTIVO' : 'INACTIVO'} />
                </td>
                <td className="py-2 px-2 text-right">
                  <button
                    type="button"
                    onClick={() => openEdit(u)}
                    className="inline-flex items-center gap-1 rounded border border-slate-300 dark:border-slate-700 px-2 py-0.5 font-semibold hover:bg-slate-100 dark:hover:bg-slate-800"
                  >
                    <Edit3 className="w-3 h-3" /> Editar / Roles
                  </button>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>

      <Modal
        open={modalOpen}
        onClose={() => setModalOpen(false)}
        title={editing ? `Editar Usuario @${editing.username}` : 'Crear Nuevo Usuario'}
        maxWidth="max-w-lg"
      >
        <form onSubmit={handleSubmit} className="space-y-3 text-xs">
          <div className="grid grid-cols-2 gap-2">
            <div>
              <label className="block font-semibold mb-1">Username *</label>
              <input
                value={form.username}
                onChange={(e) => setForm((f) => ({ ...f, username: e.target.value }))}
                required
                minLength={3}
                maxLength={50}
                placeholder="cajero2"
                className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2.5 py-1.5 font-mono"
              />
            </div>
            <div>
              <label className="block font-semibold mb-1">DNI</label>
              <div className="flex gap-1">
                <input
                  value={form.dni}
                  maxLength={8}
                  placeholder="8 dígitos"
                  onChange={(e) => setForm((f) => ({ ...f, dni: e.target.value.replace(/\D/g, '') }))}
                  className="w-full min-w-0 rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2.5 py-1.5 font-mono"
                />
                <button
                  type="button"
                  onClick={handleLookupDni}
                  disabled={lookingUpDni || form.dni.trim().length !== 8}
                  title="Autocompletar nombre desde RENIEC"
                  className="shrink-0 inline-flex items-center gap-1 rounded-lg border border-brand-300 bg-brand-50 hover:bg-brand-100 text-brand-800 dark:bg-brand-950/60 dark:border-brand-700 dark:text-brand-200 px-2.5 py-1.5 font-bold disabled:opacity-40"
                >
                  {lookingUpDni ? <Loader2 className="w-3.5 h-3.5 animate-spin" /> : <Search className="w-3.5 h-3.5" />}
                  <span>RENIEC</span>
                </button>
              </div>
            </div>
          </div>
          <div className="grid grid-cols-2 gap-2">
            <div>
              <label className="block font-semibold mb-1">Nombre Completo *</label>
              <input
                value={form.fullName}
                onChange={(e) => setForm((f) => ({ ...f, fullName: e.target.value }))}
                required
                className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2.5 py-1.5"
              />
            </div>
            <div>
              <label className="block font-semibold mb-1">Email</label>
              <input
                type="email"
                value={form.email}
                onChange={(e) => setForm((f) => ({ ...f, email: e.target.value }))}
                className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2.5 py-1.5"
              />
            </div>
          </div>
          <div className="grid grid-cols-2 gap-2">
            <div>
              <label className="block font-semibold mb-1">
                {editing ? 'Nueva Contraseña (opcional)' : 'Contraseña Inicial *'}
              </label>
              <input
                type="password"
                required={!editing}
                value={form.password}
                onChange={(e) => setForm((f) => ({ ...f, password: e.target.value }))}
                placeholder="Mín. 6 caracteres"
                className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2.5 py-1.5"
              />
            </div>
            <div>
              <label className="block font-semibold mb-1">PIN Supervisor (opcional)</label>
              <input
                type="password"
                value={form.supervisorPin}
                onChange={(e) => setForm((f) => ({ ...f, supervisorPin: e.target.value }))}
                placeholder="Solo ADMIN / QF"
                className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2.5 py-1.5 font-mono"
              />
            </div>
          </div>

          <div>
            <label className="block font-semibold mb-1">Roles Asignados *</label>
            <div className="flex flex-wrap gap-2">
              {roles.map((r) => (
                <label
                  key={r.code}
                  className="inline-flex items-center gap-1.5 rounded-lg border border-slate-300 dark:border-slate-700 px-2.5 py-1 cursor-pointer"
                >
                  <input
                    type="checkbox"
                    checked={form.selectedRoles.includes(r.code)}
                    onChange={() => toggleRole(r.code)}
                  />
                  <span className="font-mono font-bold">{r.code}</span>
                </label>
              ))}
            </div>
          </div>

          {editing && (
            <div className="flex flex-wrap gap-4 pt-1">
              <label className="inline-flex items-center gap-1.5 font-semibold cursor-pointer">
                <input
                  type="checkbox"
                  checked={form.isActive}
                  onChange={(e) => setForm((f) => ({ ...f, isActive: e.target.checked }))}
                />
                Cuenta Activa
              </label>
              <label className="inline-flex items-center gap-1.5 font-semibold text-amber-700 dark:text-amber-400 cursor-pointer">
                <input
                  type="checkbox"
                  checked={form.unlockAccount}
                  onChange={(e) => setForm((f) => ({ ...f, unlockAccount: e.target.checked }))}
                />
                <Unlock className="w-3.5 h-3.5" /> Desbloquear intentos fallidos (Login/PIN)
              </label>
            </div>
          )}

          <div className="flex justify-end gap-2 pt-2">
            <button
              type="button"
              onClick={() => setModalOpen(false)}
              className="rounded-lg border border-slate-300 px-3 py-1.5 font-semibold"
            >
              Cancelar
            </button>
            <button
              type="submit"
              disabled={saving}
              className="rounded-lg bg-brand-600 px-4 py-1.5 font-bold text-white hover:bg-brand-700 disabled:opacity-50"
            >
              {saving ? 'Guardando...' : 'Guardar Usuario'}
            </button>
          </div>
        </form>
      </Modal>
    </div>
  );
}
