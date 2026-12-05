import React, { useCallback, useEffect, useMemo, useState } from 'react';
import { Activity, Building2, Edit3, Pill, Plus, Search } from 'lucide-react';
import { Modal, StatusBadge } from '../../components/ui/DesignSystem';
import { useAppShared } from '../../core/context/AppSharedContext';
import { parseJsonSafe } from '../../core/utils/uuid';

type MasterTab = 'LABORATORIES' | 'THERAPEUTIC_ACTIONS' | 'ACTIVE_INGREDIENTS';

interface LaboratoryRow {
  id: number;
  code: string;
  name: string;
  short_name?: string | null;
  is_active: boolean;
  product_count?: number;
}

interface SimpleMasterRow {
  id: number;
  name: string;
  description?: string | null;
  product_count?: number;
}

export default function PharmaMastersPanel() {
  const { hasPermission, notify, broadcastDataChange } = useAppShared();
  const canWrite = hasPermission('CATALOG_WRITE') || hasPermission('USERS_ADMIN');

  const [activeTab, setActiveTab] = useState<MasterTab>('LABORATORIES');
  const [filterText, setFilterText] = useState('');
  const [loading, setLoading] = useState(false);

  const [laboratories, setLaboratories] = useState<LaboratoryRow[]>([]);
  const [therapeuticActions, setTherapeuticActions] = useState<SimpleMasterRow[]>([]);
  const [activeIngredients, setActiveIngredients] = useState<SimpleMasterRow[]>([]);

  // Modal de Laboratorio
  const [labModalOpen, setLabModalOpen] = useState(false);
  const [editingLab, setEditingLab] = useState<LaboratoryRow | null>(null);
  const [labForm, setLabForm] = useState({
    code: '',
    name: '',
    shortName: '',
    isActive: true,
  });

  // Modal de Accion Terapeutica o DCI
  const [simpleModalOpen, setSimpleModalOpen] = useState(false);
  const [simpleKind, setSimpleKind] = useState<'THERAPEUTIC_ACTIONS' | 'ACTIVE_INGREDIENTS'>('THERAPEUTIC_ACTIONS');
  const [editingSimple, setEditingSimple] = useState<SimpleMasterRow | null>(null);
  const [simpleForm, setSimpleForm] = useState({
    name: '',
    description: '',
  });

  const [saving, setSaving] = useState(false);

  const loadAllMasters = useCallback(async () => {
    setLoading(true);
    try {
      const [labsRes, taRes, dciRes] = await Promise.all([
        fetch('/api/v1/catalog/laboratories'),
        fetch('/api/v1/catalog/therapeutic-actions'),
        fetch('/api/v1/catalog/active-ingredients'),
      ]);
      if (labsRes.ok) setLaboratories(await labsRes.json());
      if (taRes.ok) setTherapeuticActions(await taRes.json());
      if (dciRes.ok) setActiveIngredients(await dciRes.json());
    } catch {
      notify('err', 'Error de conexión al cargar maestros farmacéuticos.');
    } finally {
      setLoading(false);
    }
  }, [notify]);

  useEffect(() => {
    loadAllMasters();
  }, [loadAllMasters]);

  const query = filterText.trim().toLowerCase();

  const filteredLabs = useMemo(() => {
    if (!query) return laboratories;
    return laboratories.filter((l) =>
      [l.code, l.name, l.short_name].some((v) => String(v || '').toLowerCase().includes(query)),
    );
  }, [laboratories, query]);

  const filteredActions = useMemo(() => {
    if (!query) return therapeuticActions;
    return therapeuticActions.filter((t) =>
      [t.name, t.description].some((v) => String(v || '').toLowerCase().includes(query)),
    );
  }, [therapeuticActions, query]);

  const filteredIngredients = useMemo(() => {
    if (!query) return activeIngredients;
    return activeIngredients.filter((ai) =>
      [ai.name, ai.description].some((v) => String(v || '').toLowerCase().includes(query)),
    );
  }, [activeIngredients, query]);

  const openNewLab = () => {
    setEditingLab(null);
    setLabForm({ code: '', name: '', shortName: '', isActive: true });
    setLabModalOpen(true);
  };

  const openEditLab = (lab: LaboratoryRow) => {
    setEditingLab(lab);
    setLabForm({
      code: lab.code || '',
      name: lab.name || '',
      shortName: lab.short_name || '',
      isActive: Boolean(lab.is_active),
    });
    setLabModalOpen(true);
  };

  const openNewSimple = (kind: 'THERAPEUTIC_ACTIONS' | 'ACTIVE_INGREDIENTS') => {
    setSimpleKind(kind);
    setEditingSimple(null);
    setSimpleForm({ name: '', description: '' });
    setSimpleModalOpen(true);
  };

  const openEditSimple = (kind: 'THERAPEUTIC_ACTIONS' | 'ACTIVE_INGREDIENTS', row: SimpleMasterRow) => {
    setSimpleKind(kind);
    setEditingSimple(row);
    setSimpleForm({
      name: row.name || '',
      description: row.description || '',
    });
    setSimpleModalOpen(true);
  };

  const handleSaveLab = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!labForm.code.trim() || !labForm.name.trim()) {
      notify('err', 'Código y nombre del laboratorio son obligatorios.');
      return;
    }
    setSaving(true);
    try {
      const url = editingLab
        ? `/api/v1/catalog/laboratories/${editingLab.id}`
        : '/api/v1/catalog/laboratories';
      const method = editingLab ? 'PUT' : 'POST';
      const payload = editingLab
        ? {
            code: labForm.code.trim(),
            name: labForm.name.trim(),
            shortName: labForm.shortName.trim(),
            isActive: labForm.isActive,
          }
        : {
            code: labForm.code.trim(),
            name: labForm.name.trim(),
            shortName: labForm.shortName.trim(),
          };
      const res = await fetch(url, {
        method,
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(payload),
      });
      const data = await parseJsonSafe(res);
      if (!res.ok) {
        notify('err', data.message || 'No se pudo guardar el laboratorio.');
        return;
      }
      notify('ok', editingLab ? 'Laboratorio actualizado.' : 'Laboratorio registrado.');
      setLabModalOpen(false);
      await loadAllMasters();
      broadcastDataChange();
    } catch {
      notify('err', 'Error de conexión al guardar laboratorio.');
    } finally {
      setSaving(false);
    }
  };

  const handleSaveSimple = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!simpleForm.name.trim()) {
      notify('err', 'El nombre es obligatorio.');
      return;
    }
    setSaving(true);
    try {
      const basePath =
        simpleKind === 'THERAPEUTIC_ACTIONS'
          ? '/api/v1/catalog/therapeutic-actions'
          : '/api/v1/catalog/active-ingredients';
      const url = editingSimple ? `${basePath}/${editingSimple.id}` : basePath;
      const method = editingSimple ? 'PUT' : 'POST';
      const res = await fetch(url, {
        method,
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          name: simpleForm.name.trim(),
          description: simpleForm.description.trim(),
        }),
      });
      const data = await parseJsonSafe(res);
      if (!res.ok) {
        notify('err', data.message || 'No se pudo guardar el registro.');
        return;
      }
      const label = simpleKind === 'THERAPEUTIC_ACTIONS' ? 'Acción terapéutica' : 'Principio activo (DCI)';
      notify('ok', editingSimple ? `${label} actualizado.` : `${label} registrado.`);
      setSimpleModalOpen(false);
      await loadAllMasters();
      broadcastDataChange();
    } catch {
      notify('err', 'Error de conexión al guardar registro.');
    } finally {
      setSaving(false);
    }
  };

  const handleOpenCreateCurrent = () => {
    if (activeTab === 'LABORATORIES') {
      openNewLab();
    } else {
      openNewSimple(activeTab);
    }
  };

  const createButtonLabel =
    activeTab === 'LABORATORIES'
      ? 'Nuevo Laboratorio'
      : activeTab === 'THERAPEUTIC_ACTIONS'
        ? 'Nueva Acción Terapéutica'
        : 'Nuevo Principio Activo (DCI)';

  return (
    <div className="rounded-xl border border-[var(--surface-border)] bg-white dark:bg-slate-900 p-4 space-y-3 text-xs shadow-sm">
      <div className="flex flex-wrap items-center justify-between gap-2 pb-2 border-b border-slate-200 dark:border-slate-800">
        <div>
          <h3 className="text-sm font-extrabold text-slate-900 dark:text-white">
            Maestros Farmacéuticos (Laboratorios, Acciones Terapéuticas y DCI)
          </h3>
          <p className="text-[11px] text-slate-500 dark:text-slate-400">
            Administre las tablas base del catálogo para el registro de productos en producción sin datos semilla.
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          <div className="relative w-60">
            <Search className="w-3.5 h-3.5 text-slate-400 absolute left-2.5 top-1/2 -translate-y-1/2" aria-hidden="true" />
            <input
              type="text"
              value={filterText}
              onChange={(e) => setFilterText(e.target.value)}
              placeholder="Buscar en maestro activo..."
              className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-800 pl-8 pr-2.5 py-1.5 text-xs text-slate-900 dark:text-white"
            />
          </div>
          {canWrite && (
            <button
              type="button"
              onClick={handleOpenCreateCurrent}
              className="inline-flex items-center gap-1.5 rounded-lg bg-brand-600 hover:bg-brand-700 text-white font-bold px-3 py-1.5 transition-colors"
            >
              <Plus className="w-3.5 h-3.5" aria-hidden="true" />
              {createButtonLabel}
            </button>
          )}
        </div>
      </div>

      {/* Sub-pestañas */}
      <div className="flex flex-wrap gap-2">
        <button
          type="button"
          onClick={() => setActiveTab('LABORATORIES')}
          className={`inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg border font-bold transition-colors ${
            activeTab === 'LABORATORIES'
              ? 'bg-brand-600 text-white border-brand-600'
              : 'bg-slate-50 dark:bg-slate-800 border-[var(--surface-border)] text-slate-700 dark:text-slate-200 hover:bg-[var(--surface-tint)]'
          }`}
        >
          <Building2 className="w-3.5 h-3.5" aria-hidden="true" />
          Laboratorios
          <span className="px-1.5 py-0.2 rounded-full text-[10px] bg-black/15 dark:bg-white/15 tabular-nums">
            {laboratories.length}
          </span>
        </button>

        <button
          type="button"
          onClick={() => setActiveTab('THERAPEUTIC_ACTIONS')}
          className={`inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg border font-bold transition-colors ${
            activeTab === 'THERAPEUTIC_ACTIONS'
              ? 'bg-brand-600 text-white border-brand-600'
              : 'bg-slate-50 dark:bg-slate-800 border-[var(--surface-border)] text-slate-700 dark:text-slate-200 hover:bg-[var(--surface-tint)]'
          }`}
        >
          <Activity className="w-3.5 h-3.5" aria-hidden="true" />
          Acciones Terapéuticas
          <span className="px-1.5 py-0.2 rounded-full text-[10px] bg-black/15 dark:bg-white/15 tabular-nums">
            {therapeuticActions.length}
          </span>
        </button>

        <button
          type="button"
          onClick={() => setActiveTab('ACTIVE_INGREDIENTS')}
          className={`inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg border font-bold transition-colors ${
            activeTab === 'ACTIVE_INGREDIENTS'
              ? 'bg-brand-600 text-white border-brand-600'
              : 'bg-slate-50 dark:bg-slate-800 border-[var(--surface-border)] text-slate-700 dark:text-slate-200 hover:bg-[var(--surface-tint)]'
          }`}
        >
          <Pill className="w-3.5 h-3.5" aria-hidden="true" />
          Principios Activos / DCI
          <span className="px-1.5 py-0.2 rounded-full text-[10px] bg-black/15 dark:bg-white/15 tabular-nums">
            {activeIngredients.length}
          </span>
        </button>
      </div>

      {/* Tabla Laboratorios */}
      {activeTab === 'LABORATORIES' && (
        <div className="overflow-x-auto">
          {filteredLabs.length === 0 ? (
            <div className="py-8 text-center rounded-xl border border-dashed border-slate-300 dark:border-slate-700 space-y-2">
              <p className="text-slate-500 dark:text-slate-400">
                {loading
                  ? 'Cargando laboratorios...'
                  : query
                    ? 'No hay laboratorios que coincidan con el filtro.'
                    : 'No existen laboratorios registrados todavía.'}
              </p>
              {canWrite && !loading && !query && (
                <button
                  type="button"
                  onClick={openNewLab}
                  className="inline-flex items-center gap-1 rounded-lg bg-brand-600 hover:bg-brand-700 text-white font-bold px-3 py-1.5"
                >
                  <Plus className="w-3.5 h-3.5" aria-hidden="true" /> Registrar primer laboratorio
                </button>
              )}
            </div>
          ) : (
            <table className="w-full text-left border-collapse">
              <thead className="bg-slate-50 dark:bg-slate-800/70 text-slate-500">
                <tr>
                  <th className="py-2 px-2">Código</th>
                  <th className="py-2 px-2">Nombre Completo</th>
                  <th className="py-2 px-2">Nombre Corto</th>
                  <th className="py-2 px-2 text-right">Productos</th>
                  <th className="py-2 px-2 text-center">Estado</th>
                  {canWrite && <th className="py-2 px-2 text-right">Acción</th>}
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-200 dark:divide-slate-800">
                {filteredLabs.map((lab) => (
                  <tr key={lab.id} className="hover:bg-slate-50 dark:hover:bg-slate-800/40">
                    <td className="py-2 px-2 font-mono font-bold text-slate-700 dark:text-slate-200">
                      {lab.code}
                    </td>
                    <td className="py-2 px-2 font-bold text-slate-900 dark:text-white">{lab.name}</td>
                    <td className="py-2 px-2 text-slate-600 dark:text-slate-300">
                      {lab.short_name || '—'}
                    </td>
                    <td className="py-2 px-2 text-right tabular-nums">{lab.product_count ?? 0}</td>
                    <td className="py-2 px-2 text-center">
                      <StatusBadge status={lab.is_active ? 'ACTIVO' : 'INACTIVO'} />
                    </td>
                    {canWrite && (
                      <td className="py-2 px-2 text-right">
                        <button
                          type="button"
                          onClick={() => openEditLab(lab)}
                          className="inline-flex items-center gap-1 rounded border border-slate-300 dark:border-slate-700 px-2 py-0.5 font-semibold hover:bg-slate-100 dark:hover:bg-slate-800"
                        >
                          <Edit3 className="w-3 h-3" aria-hidden="true" /> Editar
                        </button>
                      </td>
                    )}
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </div>
      )}

      {/* Tabla Acciones Terapéuticas */}
      {activeTab === 'THERAPEUTIC_ACTIONS' && (
        <div className="overflow-x-auto">
          {filteredActions.length === 0 ? (
            <div className="py-8 text-center rounded-xl border border-dashed border-slate-300 dark:border-slate-700 space-y-2">
              <p className="text-slate-500 dark:text-slate-400">
                {loading
                  ? 'Cargando acciones terapéuticas...'
                  : query
                    ? 'No hay acciones terapéuticas que coincidan con el filtro.'
                    : 'No existen acciones terapéuticas registradas todavía.'}
              </p>
              {canWrite && !loading && !query && (
                <button
                  type="button"
                  onClick={() => openNewSimple('THERAPEUTIC_ACTIONS')}
                  className="inline-flex items-center gap-1 rounded-lg bg-brand-600 hover:bg-brand-700 text-white font-bold px-3 py-1.5"
                >
                  <Plus className="w-3.5 h-3.5" aria-hidden="true" /> Registrar primera acción terapéutica
                </button>
              )}
            </div>
          ) : (
            <table className="w-full text-left border-collapse">
              <thead className="bg-slate-50 dark:bg-slate-800/70 text-slate-500">
                <tr>
                  <th className="py-2 px-2">Acción Terapéutica</th>
                  <th className="py-2 px-2">Descripción Clínica</th>
                  <th className="py-2 px-2 text-right">Productos</th>
                  {canWrite && <th className="py-2 px-2 text-right">Acción</th>}
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-200 dark:divide-slate-800">
                {filteredActions.map((ta) => (
                  <tr key={ta.id} className="hover:bg-slate-50 dark:hover:bg-slate-800/40">
                    <td className="py-2 px-2 font-bold text-slate-900 dark:text-white">{ta.name}</td>
                    <td className="py-2 px-2 text-slate-600 dark:text-slate-300">
                      {ta.description || '—'}
                    </td>
                    <td className="py-2 px-2 text-right tabular-nums">{ta.product_count ?? 0}</td>
                    {canWrite && (
                      <td className="py-2 px-2 text-right">
                        <button
                          type="button"
                          onClick={() => openEditSimple('THERAPEUTIC_ACTIONS', ta)}
                          className="inline-flex items-center gap-1 rounded border border-slate-300 dark:border-slate-700 px-2 py-0.5 font-semibold hover:bg-slate-100 dark:hover:bg-slate-800"
                        >
                          <Edit3 className="w-3 h-3" aria-hidden="true" /> Editar
                        </button>
                      </td>
                    )}
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </div>
      )}

      {/* Tabla Principios Activos / DCI */}
      {activeTab === 'ACTIVE_INGREDIENTS' && (
        <div className="overflow-x-auto">
          {filteredIngredients.length === 0 ? (
            <div className="py-8 text-center rounded-xl border border-dashed border-slate-300 dark:border-slate-700 space-y-2">
              <p className="text-slate-500 dark:text-slate-400">
                {loading
                  ? 'Cargando principios activos (DCI)...'
                  : query
                    ? 'No hay principios activos que coincidan con el filtro.'
                    : 'No existen principios activos (DCI) registrados todavía.'}
              </p>
              {canWrite && !loading && !query && (
                <button
                  type="button"
                  onClick={() => openNewSimple('ACTIVE_INGREDIENTS')}
                  className="inline-flex items-center gap-1 rounded-lg bg-brand-600 hover:bg-brand-700 text-white font-bold px-3 py-1.5"
                >
                  <Plus className="w-3.5 h-3.5" aria-hidden="true" /> Registrar primer principio activo
                </button>
              )}
            </div>
          ) : (
            <table className="w-full text-left border-collapse">
              <thead className="bg-slate-50 dark:bg-slate-800/70 text-slate-500">
                <tr>
                  <th className="py-2 px-2">Principio Activo (DCI)</th>
                  <th className="py-2 px-2">Descripción Farmacológica</th>
                  <th className="py-2 px-2 text-right">Productos</th>
                  {canWrite && <th className="py-2 px-2 text-right">Acción</th>}
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-200 dark:divide-slate-800">
                {filteredIngredients.map((ai) => (
                  <tr key={ai.id} className="hover:bg-slate-50 dark:hover:bg-slate-800/40">
                    <td className="py-2 px-2 font-bold text-brand-700 dark:text-brand-300">{ai.name}</td>
                    <td className="py-2 px-2 text-slate-600 dark:text-slate-300">
                      {ai.description || '—'}
                    </td>
                    <td className="py-2 px-2 text-right tabular-nums">{ai.product_count ?? 0}</td>
                    {canWrite && (
                      <td className="py-2 px-2 text-right">
                        <button
                          type="button"
                          onClick={() => openEditSimple('ACTIVE_INGREDIENTS', ai)}
                          className="inline-flex items-center gap-1 rounded border border-slate-300 dark:border-slate-700 px-2 py-0.5 font-semibold hover:bg-slate-100 dark:hover:bg-slate-800"
                        >
                          <Edit3 className="w-3 h-3" aria-hidden="true" /> Editar
                        </button>
                      </td>
                    )}
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </div>
      )}

      {/* Modal Crear/Editar Laboratorio */}
      <Modal
        open={labModalOpen}
        onClose={() => setLabModalOpen(false)}
        title={editingLab ? `Editar Laboratorio (${editingLab.code})` : 'Registrar Nuevo Laboratorio'}
        maxWidth="max-w-md"
      >
        <form onSubmit={handleSaveLab} className="space-y-3 text-xs">
          <div className="grid grid-cols-2 gap-2">
            <div>
              <label htmlFor="lab-code" className="block font-semibold mb-1">
                Código (máx. 20) *
              </label>
              <input
                id="lab-code"
                required
                maxLength={20}
                autoFocus
                value={labForm.code}
                onChange={(e) => setLabForm((f) => ({ ...f, code: e.target.value.toUpperCase() }))}
                placeholder="MEDIFARMA"
                className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2.5 py-1.5 font-mono uppercase"
              />
            </div>
            <div>
              <label htmlFor="lab-short" className="block font-semibold mb-1">
                Nombre Corto
              </label>
              <input
                id="lab-short"
                value={labForm.shortName}
                onChange={(e) => setLabForm((f) => ({ ...f, shortName: e.target.value }))}
                placeholder="MEDIFARMA"
                className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2.5 py-1.5"
              />
            </div>
          </div>

          <div>
            <label htmlFor="lab-name" className="block font-semibold mb-1">
              Nombre / Razón Social *
            </label>
            <input
              id="lab-name"
              required
              value={labForm.name}
              onChange={(e) => setLabForm((f) => ({ ...f, name: e.target.value }))}
              placeholder="MEDIFARMA S.A."
              className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2.5 py-1.5"
            />
          </div>

          {editingLab && (
            <label className="inline-flex items-center gap-2 font-semibold cursor-pointer">
              <input
                type="checkbox"
                checked={labForm.isActive}
                onChange={(e) => setLabForm((f) => ({ ...f, isActive: e.target.checked }))}
              />
              Laboratorio activo (visible al crear/editar productos)
            </label>
          )}

          <div className="flex justify-end gap-2 pt-2 border-t border-slate-200 dark:border-slate-700">
            <button
              type="button"
              onClick={() => setLabModalOpen(false)}
              className="rounded-lg border border-slate-300 dark:border-slate-700 px-3 py-1.5 font-semibold"
            >
              Cancelar
            </button>
            <button
              type="submit"
              disabled={saving}
              className="rounded-lg bg-brand-600 hover:bg-brand-700 text-white font-bold px-4 py-1.5 disabled:opacity-50"
            >
              {saving ? 'Guardando...' : 'Guardar Laboratorio'}
            </button>
          </div>
        </form>
      </Modal>

      {/* Modal Crear/Editar Accion Terapeutica o Principio Activo (DCI) */}
      <Modal
        open={simpleModalOpen}
        onClose={() => setSimpleModalOpen(false)}
        title={
          editingSimple
            ? simpleKind === 'THERAPEUTIC_ACTIONS'
              ? 'Editar Acción Terapéutica'
              : 'Editar Principio Activo (DCI)'
            : simpleKind === 'THERAPEUTIC_ACTIONS'
              ? 'Registrar Nueva Acción Terapéutica'
              : 'Registrar Nuevo Principio Activo (DCI)'
        }
        maxWidth="max-w-md"
      >
        <form onSubmit={handleSaveSimple} className="space-y-3 text-xs">
          <div>
            <label htmlFor="simple-master-name" className="block font-semibold mb-1">
              {simpleKind === 'THERAPEUTIC_ACTIONS' ? 'Nombre de Acción Terapéutica *' : 'Nombre DCI *'}
            </label>
            <input
              id="simple-master-name"
              required
              autoFocus
              value={simpleForm.name}
              onChange={(e) => setSimpleForm((f) => ({ ...f, name: e.target.value }))}
              placeholder={
                simpleKind === 'THERAPEUTIC_ACTIONS'
                  ? 'ANALGESICO / ANTIPIRETICO'
                  : 'PARACETAMOL'
              }
              className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2.5 py-1.5"
            />
          </div>

          <div>
            <label htmlFor="simple-master-desc" className="block font-semibold mb-1">
              Descripción / Observación Clínica
            </label>
            <textarea
              id="simple-master-desc"
              rows={3}
              value={simpleForm.description}
              onChange={(e) => setSimpleForm((f) => ({ ...f, description: e.target.value }))}
              placeholder={
                simpleKind === 'THERAPEUTIC_ACTIONS'
                  ? 'Alivio sintomático del dolor leve a moderado y fiebre'
                  : 'Analgésico y antipirético no opioide'
              }
              className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2.5 py-1.5"
            />
          </div>

          <div className="flex justify-end gap-2 pt-2 border-t border-slate-200 dark:border-slate-700">
            <button
              type="button"
              onClick={() => setSimpleModalOpen(false)}
              className="rounded-lg border border-slate-300 dark:border-slate-700 px-3 py-1.5 font-semibold"
            >
              Cancelar
            </button>
            <button
              type="submit"
              disabled={saving}
              className="rounded-lg bg-brand-600 hover:bg-brand-700 text-white font-bold px-4 py-1.5 disabled:opacity-50"
            >
              {saving ? 'Guardando...' : 'Guardar Registro'}
            </button>
          </div>
        </form>
      </Modal>
    </div>
  );
}
