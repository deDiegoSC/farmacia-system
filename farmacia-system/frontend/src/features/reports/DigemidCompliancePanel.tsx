import React, { useCallback, useEffect, useState } from 'react';
import {
  Activity,
  Building2,
  Download,
  Edit3,
  FileSpreadsheet,
  Lock,
  Plus,
  ShieldAlert,
  Trash2,
} from 'lucide-react';
import { formatDatePE, formatPEN, Modal, StatusBadge } from '../../components/ui/DesignSystem';
import { useAppShared } from '../../core/context/AppSharedContext';
import { parseJsonSafe } from '../../core/utils/uuid';
import { Product } from '../../types/pharmacy';

type DigemidTab =
  | 'OPPF_PRICES'
  | 'PSYCHOTROPIC_QUARTERLY'
  | 'PHARMACOVIGILANCE'
  | 'DISPOSALS'
  | 'ADMIN_CHANGES';

export default function DigemidCompliancePanel() {
  const { warehouseId, dataVersion, hasPermission, notify, broadcastDataChange } = useAppShared();

  const canManageReg = hasPermission('USERS_ADMIN') || hasPermission('POS_VOID_SALE');
  const canWritePharma = canManageReg || hasPermission('CATALOG_WRITE');
  const canWriteDisposal = canManageReg || hasPermission('INVENTORY_ADJUST');

  const [tab, setTab] = useState<DigemidTab>('OPPF_PRICES');
  const [products, setProducts] = useState<Product[]>([]);
  const [sectionError, setSectionError] = useState<string | null>(null);

  // 1. Precios OPPF
  const [oppfOnlyCode, setOppfOnlyCode] = useState(false);
  const [oppfOnlyStock, setOppfOnlyStock] = useState(false);
  const [oppfData, setOppfData] = useState<any>({ branch: {}, items: [], totalActiveProducts: 0, withDigemidCodeCount: 0 });

  // 2. Balance Trimestral Psicotropicos
  const currentYear = new Date().getFullYear();
  const currentQuarter = Math.floor(new Date().getMonth() / 3) + 1;
  const [psyYear, setPsyYear] = useState<number>(currentYear);
  const [psyQuarter, setPsyQuarter] = useState<number>(currentQuarter);
  const [psyData, setPsyData] = useState<any>({ balanceRows: [], prescriptions: [] });

  // 3. Farmacovigilancia
  const [pvRows, setPvRows] = useState<any[]>([]);
  const [pvModalOpen, setPvModalOpen] = useState(false);
  const [editingPv, setEditingPv] = useState<any | null>(null);
  const [pvForm, setPvForm] = useState({
    reportType: 'SRAM',
    eventDate: new Date().toISOString().slice(0, 10),
    patientInitials: '',
    patientAge: '',
    patientSex: 'NO_ESP',
    productId: '',
    productNameSnapshot: '',
    lotCode: '',
    sanitaryRegistration: '',
    severity: 'LEVE',
    adverseEventDescription: '',
    actionTaken: '',
    ereportingCode: '',
    status: 'BORRADOR',
  });

  // 4. Saldos Descartables y Bajas
  const [disposalData, setDisposalData] = useState<any>({ candidates: [], records: [] });
  const [dispModalOpen, setDispModalOpen] = useState(false);
  const [editingDisp, setEditingDisp] = useState<any | null>(null);
  const [dispForm, setDispForm] = useState({
    disposalType: 'DESTRUCCION_VENCIDO',
    productId: '',
    lotId: '',
    quantityBase: '',
    reason: '',
    actNumber: '',
    entityName: 'DIRIS / DIRESA',
    status: 'PENDIENTE',
    disposalDate: new Date().toISOString().slice(0, 10),
    deductStock: false,
    supervisorPin: '',
  });

  // 5. Cambios Administrativos
  const [adminChanges, setAdminChanges] = useState<any[]>([]);
  const [changeModalOpen, setChangeModalOpen] = useState(false);
  const [editingChange, setEditingChange] = useState<any | null>(null);
  const [changeForm, setChangeForm] = useState({
    changeType: 'CAMBIO_DIRECTOR_TECNICO',
    effectiveDate: new Date().toISOString().slice(0, 10),
    entityName: 'DIRIS / DIRESA',
    expedientNumber: '',
    qfName: '',
    qfCqfp: '',
    summary: '',
    status: 'PENDIENTE',
  });

  const [saving, setSaving] = useState(false);

  const downloadExcel = async (url: string, filename: string) => {
    try {
      const res = await fetch(url);
      if (!res.ok) {
        const err = await parseJsonSafe(res);
        notify('err', err?.message || 'No se pudo exportar el archivo Excel.');
        return;
      }
      const blob = await res.blob();
      const objUrl = window.URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = objUrl;
      a.download = filename;
      document.body.appendChild(a);
      a.click();
      a.remove();
      window.URL.revokeObjectURL(objUrl);
      notify('ok', `Archivo ${filename} descargado.`);
    } catch {
      notify('err', 'Error de conexión al exportar Excel.');
    }
  };

  const loadProducts = useCallback(async () => {
    try {
      const res = await fetch(`/api/catalog/products?q=&warehouseId=${warehouseId}`);
      if (res.ok) setProducts(await res.json());
    } catch {
      // ignore
    }
  }, [warehouseId]);

  const loadTab = useCallback(async () => {
    setSectionError(null);
    try {
      if (tab === 'OPPF_PRICES') {
        const res = await fetch(
          `/api/v1/reports/digemid/oppf-prices?warehouseId=${warehouseId}&onlyWithDigemidCode=${oppfOnlyCode}&onlyWithStock=${oppfOnlyStock}`,
        );
        const data = await parseJsonSafe(res);
        if (!res.ok) {
          setSectionError(data?.message || 'No se pudo cargar el reporte OPPF.');
          return;
        }
        setOppfData(data);
      } else if (tab === 'PSYCHOTROPIC_QUARTERLY') {
        const res = await fetch(
          `/api/v1/reports/digemid/psychotropic-balance?warehouseId=${warehouseId}&year=${psyYear}&quarter=${psyQuarter}`,
        );
        const data = await parseJsonSafe(res);
        if (!res.ok) {
          setSectionError(
            res.status === 403
              ? 'Acceso restringido: requiere rol Químico Farmacéutico o Administrador.'
              : data?.message || 'No se pudo cargar el balance trimestral.',
          );
          return;
        }
        setPsyData(data);
      } else if (tab === 'PHARMACOVIGILANCE') {
        const res = await fetch('/api/v1/reports/digemid/pharmacovigilance');
        const data = await parseJsonSafe(res);
        if (!res.ok) {
          setSectionError(data?.message || 'No se pudieron cargar los reportes de farmacovigilancia.');
          return;
        }
        setPvRows(Array.isArray(data) ? data : []);
      } else if (tab === 'DISPOSALS') {
        const res = await fetch(`/api/v1/reports/digemid/disposals?warehouseId=${warehouseId}`);
        const data = await parseJsonSafe(res);
        if (!res.ok) {
          setSectionError(data?.message || 'No se pudieron cargar los saldos descartables y bajas.');
          return;
        }
        setDisposalData(data);
      } else if (tab === 'ADMIN_CHANGES') {
        const res = await fetch('/api/v1/reports/digemid/admin-changes');
        const data = await parseJsonSafe(res);
        if (!res.ok) {
          setSectionError(
            res.status === 403
              ? 'Acceso restringido: requiere rol Químico Farmacéutico o Administrador.'
              : data?.message || 'No se pudieron cargar los cambios administrativos.',
          );
          return;
        }
        setAdminChanges(Array.isArray(data) ? data : []);
      }
    } catch {
      setSectionError('Error de conexión con el servidor.');
    }
  }, [tab, warehouseId, oppfOnlyCode, oppfOnlyStock, psyYear, psyQuarter]);

  useEffect(() => {
    loadProducts();
  }, [loadProducts, dataVersion]);

  useEffect(() => {
    loadTab();
  }, [loadTab, dataVersion]);

  // Handlers Farmacovigilancia
  const openNewPv = () => {
    setEditingPv(null);
    setPvForm({
      reportType: 'SRAM',
      eventDate: new Date().toISOString().slice(0, 10),
      patientInitials: '',
      patientAge: '',
      patientSex: 'NO_ESP',
      productId: '',
      productNameSnapshot: '',
      lotCode: '',
      sanitaryRegistration: '',
      severity: 'LEVE',
      adverseEventDescription: '',
      actionTaken: '',
      ereportingCode: '',
      status: 'BORRADOR',
    });
    setPvModalOpen(true);
  };

  const openEditPv = (row: any) => {
    setEditingPv(row);
    setPvForm({
      reportType: row.report_type || 'SRAM',
      eventDate: String(row.event_date || '').slice(0, 10),
      patientInitials: row.patient_initials || '',
      patientAge: row.patient_age != null ? String(row.patient_age) : '',
      patientSex: row.patient_sex || 'NO_ESP',
      productId: row.product_id ? String(row.product_id) : '',
      productNameSnapshot: row.product_name_snapshot || '',
      lotCode: row.lot_code || '',
      sanitaryRegistration: row.sanitary_registration || '',
      severity: row.severity || 'LEVE',
      adverseEventDescription: row.adverse_event_description || '',
      actionTaken: row.action_taken || '',
      ereportingCode: row.ereporting_code || '',
      status: row.status || 'BORRADOR',
    });
    setPvModalOpen(true);
  };

  const handleSavePv = async (e: React.FormEvent) => {
    e.preventDefault();
    setSaving(true);
    try {
      const url = editingPv
        ? `/api/v1/reports/digemid/pharmacovigilance/${editingPv.id}`
        : '/api/v1/reports/digemid/pharmacovigilance';
      const method = editingPv ? 'PUT' : 'POST';
      const body = editingPv
        ? {
            severity: pvForm.severity,
            adverseEventDescription: pvForm.adverseEventDescription,
            actionTaken: pvForm.actionTaken,
            ereportingCode: pvForm.ereportingCode,
            status: pvForm.status,
          }
        : {
            reportType: pvForm.reportType,
            eventDate: pvForm.eventDate,
            patientInitials: pvForm.patientInitials,
            patientAge: pvForm.patientAge ? Number(pvForm.patientAge) : null,
            patientSex: pvForm.patientSex,
            productId: pvForm.productId ? Number(pvForm.productId) : null,
            productNameSnapshot: pvForm.productNameSnapshot,
            lotCode: pvForm.lotCode,
            sanitaryRegistration: pvForm.sanitaryRegistration,
            severity: pvForm.severity,
            adverseEventDescription: pvForm.adverseEventDescription,
            actionTaken: pvForm.actionTaken,
            ereportingCode: pvForm.ereportingCode,
            status: pvForm.status,
          };
      const res = await fetch(url, {
        method,
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(body),
      });
      const data = await parseJsonSafe(res);
      if (!res.ok) {
        notify('err', data?.message || 'No se pudo guardar la notificación.');
        return;
      }
      notify('ok', editingPv ? 'Notificación actualizada.' : 'Notificación de farmacovigilancia registrada.');
      setPvModalOpen(false);
      loadTab();
    } catch {
      notify('err', 'Error de conexión al guardar notificación.');
    } finally {
      setSaving(false);
    }
  };

  // Handlers Saldos Descartables
  const openNewDisposal = (candidate?: any) => {
    setEditingDisp(null);
    setDispForm({
      disposalType: candidate?.is_controlled ? 'CONTROLADO_ENTREGA_DIRIS' : 'DESTRUCCION_VENCIDO',
      productId: candidate ? String(candidate.product_id) : String(products[0]?.id || ''),
      lotId: candidate ? String(candidate.lot_id) : '',
      quantityBase: candidate ? String(candidate.stock_base) : '',
      reason: candidate ? `Lote ${candidate.lot_code} vencido o en cuarentena` : '',
      actNumber: '',
      entityName: 'DIRIS / DIRESA',
      status: 'PENDIENTE',
      disposalDate: new Date().toISOString().slice(0, 10),
      deductStock: Boolean(candidate),
      supervisorPin: '',
    });
    setDispModalOpen(true);
  };

  const openEditDisposal = (row: any) => {
    setEditingDisp(row);
    setDispForm({
      disposalType: row.disposal_type || 'DESTRUCCION_VENCIDO',
      productId: String(row.product_id || ''),
      lotId: row.lot_id ? String(row.lot_id) : '',
      quantityBase: String(row.quantity_base || ''),
      reason: row.reason || '',
      actNumber: row.act_number || '',
      entityName: row.entity_name || '',
      status: row.status || 'PENDIENTE',
      disposalDate: String(row.disposal_date || '').slice(0, 10),
      deductStock: false,
      supervisorPin: '',
    });
    setDispModalOpen(true);
  };

  const handleSaveDisposal = async (e: React.FormEvent) => {
    e.preventDefault();
    setSaving(true);
    try {
      const url = editingDisp
        ? `/api/v1/reports/digemid/disposals/${editingDisp.id}`
        : '/api/v1/reports/digemid/disposals';
      const method = editingDisp ? 'PUT' : 'POST';
      const body = editingDisp
        ? {
            actNumber: dispForm.actNumber,
            entityName: dispForm.entityName,
            status: dispForm.status,
            disposalDate: dispForm.disposalDate,
          }
        : {
            warehouseId,
            disposalType: dispForm.disposalType,
            productId: Number(dispForm.productId),
            lotId: dispForm.lotId ? Number(dispForm.lotId) : null,
            quantityBase: Number(dispForm.quantityBase),
            reason: dispForm.reason,
            actNumber: dispForm.actNumber,
            entityName: dispForm.entityName,
            status: dispForm.status,
            disposalDate: dispForm.disposalDate,
            deductStock: dispForm.deductStock,
            supervisorPin: dispForm.supervisorPin,
          };
      const res = await fetch(url, {
        method,
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(body),
      });
      const data = await parseJsonSafe(res);
      if (!res.ok) {
        notify('err', data?.message || 'No se pudo guardar el acta de baja.');
        return;
      }
      notify('ok', editingDisp ? 'Acta de baja actualizada.' : 'Acta de baja / saldo descartable registrada.');
      setDispModalOpen(false);
      broadcastDataChange();
      loadTab();
    } catch {
      notify('err', 'Error de conexión al guardar acta de baja.');
    } finally {
      setSaving(false);
    }
  };

  // Handlers Cambios Administrativos
  const openNewChange = () => {
    setEditingChange(null);
    setChangeForm({
      changeType: 'CAMBIO_DIRECTOR_TECNICO',
      effectiveDate: new Date().toISOString().slice(0, 10),
      entityName: 'DIRIS / DIRESA',
      expedientNumber: '',
      qfName: '',
      qfCqfp: '',
      summary: '',
      status: 'PENDIENTE',
    });
    setChangeModalOpen(true);
  };

  const openEditChange = (row: any) => {
    setEditingChange(row);
    setChangeForm({
      changeType: row.change_type || 'CAMBIO_DIRECTOR_TECNICO',
      effectiveDate: String(row.effective_date || '').slice(0, 10),
      entityName: row.entity_name || 'DIRIS / DIRESA',
      expedientNumber: row.expedient_number || '',
      qfName: row.qf_name || '',
      qfCqfp: row.qf_cqfp || '',
      summary: row.summary || '',
      status: row.status || 'PENDIENTE',
    });
    setChangeModalOpen(true);
  };

  const handleSaveChange = async (e: React.FormEvent) => {
    e.preventDefault();
    setSaving(true);
    try {
      const url = editingChange
        ? `/api/v1/reports/digemid/admin-changes/${editingChange.id}`
        : '/api/v1/reports/digemid/admin-changes';
      const method = editingChange ? 'PUT' : 'POST';
      const body = editingChange
        ? {
            expedientNumber: changeForm.expedientNumber,
            status: changeForm.status,
            summary: changeForm.summary,
          }
        : changeForm;
      const res = await fetch(url, {
        method,
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(body),
      });
      const data = await parseJsonSafe(res);
      if (!res.ok) {
        notify('err', data?.message || 'No se pudo guardar el cambio administrativo.');
        return;
      }
      notify('ok', editingChange ? 'Comunicación actualizada.' : 'Cambio administrativo registrado.');
      setChangeModalOpen(false);
      loadTab();
    } catch {
      notify('err', 'Error de conexión al guardar cambio administrativo.');
    } finally {
      setSaving(false);
    }
  };

  return (
    <div className="space-y-3 text-xs">
      {/* Navegacion de 5 reportes regulatorios */}
      <div className="bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl p-3 shadow-sm space-y-2">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div>
            <h3 className="text-sm font-extrabold text-slate-900 dark:text-white">
              Cumplimiento Regulatorio Peruano (DIGEMID / DIRIS / DIRESA / CENAFyT)
            </h3>
            <p className="text-[11px] text-slate-500 dark:text-slate-400">
              Reportes obligatorios D.S. 014-2011-SA, D.S. 023-2001-SA, eReporting CENAFyT y comunicaciones administrativas.
            </p>
          </div>
        </div>

        <div className="flex flex-wrap gap-1.5">
          {(
            [
              { id: 'OPPF_PRICES', label: '1. Precios OPPF (Mensual)', icon: FileSpreadsheet },
              { id: 'PSYCHOTROPIC_QUARTERLY', label: '2. Balance Psicotrópicos (Trimestral)', icon: ShieldAlert },
              { id: 'PHARMACOVIGILANCE', label: '3. Farmacovigilancia eReporting', icon: Activity },
              { id: 'DISPOSALS', label: '4. Saldos Descartables y Bajas', icon: Trash2 },
              { id: 'ADMIN_CHANGES', label: '5. Cambios Administrativos DIRIS', icon: Building2 },
            ] as const
          ).map((item) => {
            const Icon = item.icon;
            return (
              <button
                key={item.id}
                type="button"
                onClick={() => setTab(item.id)}
                className={`inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg font-bold border transition-colors ${
                  tab === item.id
                    ? 'bg-brand-600 text-white border-brand-600'
                    : 'bg-slate-50 dark:bg-slate-900 text-slate-700 dark:text-slate-200 border-slate-200 dark:border-slate-700 hover:bg-slate-100 dark:hover:bg-slate-700'
                }`}
              >
                <Icon className="w-3.5 h-3.5" aria-hidden="true" />
                {item.label}
              </button>
            );
          })}
        </div>
      </div>

      {sectionError && (
        <div
          role="alert"
          className="rounded-xl border border-amber-300 dark:border-amber-800 bg-amber-50 dark:bg-amber-950/50 px-4 py-2.5 text-amber-900 dark:text-amber-200 font-semibold"
        >
          {sectionError}
        </div>
      )}

      {/* 1. REPORTE MENSUAL DE PRECIOS OPPF */}
      {tab === 'OPPF_PRICES' && !sectionError && (
        <div className="bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl p-4 shadow-sm space-y-3">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div>
              <h4 className="font-bold text-slate-900 dark:text-white">
                Observatorio Peruano de Productos Farmacéuticos (OPPF — D.S. N.° 014-2011-SA)
              </h4>
              <p className="text-[11px] text-slate-500 dark:text-slate-400">
                RUC: <span className="font-mono font-bold">{oppfData.branch?.ruc || '—'}</span> · Cobertura código DIGEMID:{' '}
                <b>{oppfData.withDigemidCodeCount}</b> / {oppfData.totalActiveProducts} productos activos
              </p>
            </div>
            <div className="flex flex-wrap items-center gap-3">
              <label className="inline-flex items-center gap-1.5 cursor-pointer font-medium">
                <input
                  type="checkbox"
                  checked={oppfOnlyCode}
                  onChange={(e) => setOppfOnlyCode(e.target.checked)}
                />
                Solo con Cód. DIGEMID
              </label>
              <label className="inline-flex items-center gap-1.5 cursor-pointer font-medium">
                <input
                  type="checkbox"
                  checked={oppfOnlyStock}
                  onChange={(e) => setOppfOnlyStock(e.target.checked)}
                />
                Solo con stock
              </label>
              <button
                type="button"
                onClick={() =>
                  downloadExcel(
                    `/api/v1/reports/digemid/oppf-prices/excel?warehouseId=${warehouseId}&onlyWithDigemidCode=${oppfOnlyCode}&onlyWithStock=${oppfOnlyStock}`,
                    'Reporte_Precios_OPPF_DIGEMID.xlsx',
                  )
                }
                className="inline-flex items-center gap-1.5 rounded-lg bg-emerald-700 hover:bg-emerald-800 text-white font-bold px-3 py-1.5"
              >
                <Download className="w-3.5 h-3.5" /> Exportar Excel OPPF (.xlsx)
              </button>
            </div>
          </div>

          <div className="overflow-x-auto">
            <table className="w-full text-left border-collapse">
              <thead>
                <tr className="border-b border-slate-200 dark:border-slate-700 text-slate-500">
                  <th className="py-2 px-2">Cód. DIGEMID</th>
                  <th className="py-2 px-2">SKU</th>
                  <th className="py-2 px-2">Producto</th>
                  <th className="py-2 px-2">Laboratorio</th>
                  <th className="py-2 px-2">Reg. Sanitario</th>
                  <th className="py-2 px-2">Empaque</th>
                  <th className="py-2 px-2 text-right">Precio Emp.</th>
                  <th className="py-2 px-2 text-right">Precio Unit.</th>
                  <th className="py-2 px-2 text-right">Stock</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-200 dark:divide-slate-700">
                {(oppfData.items || []).map((it: any) => (
                  <tr key={it.productId}>
                    <td className="py-2 px-2 font-mono font-bold text-brand-700 dark:text-brand-300">
                      {it.digemidCode || <span className="text-amber-600">Sin código</span>}
                    </td>
                    <td className="py-2 px-2 font-mono">{it.sku}</td>
                    <td className="py-2 px-2 font-semibold">{it.productName}</td>
                    <td className="py-2 px-2">{it.laboratoryName}</td>
                    <td className="py-2 px-2 font-mono">{it.sanitaryRegistration || '—'}</td>
                    <td className="py-2 px-2">{it.packPresentation}</td>
                    <td className="py-2 px-2 text-right font-bold tabular-nums">{formatPEN(it.packPrice)}</td>
                    <td className="py-2 px-2 text-right tabular-nums">{formatPEN(it.unitPrice)}</td>
                    <td className="py-2 px-2 text-right tabular-nums">{it.stockBase}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>
      )}

      {/* 2. BALANCE TRIMESTRAL DE PSICOTROPICOS Y ESTUPEFACIENTES */}
      {tab === 'PSYCHOTROPIC_QUARTERLY' && !sectionError && (
        <div className="bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl p-4 shadow-sm space-y-4">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div>
              <h4 className="font-bold text-slate-900 dark:text-white">
                Balance Trimestral de Psicotrópicos y Estupefacientes (D.S. N.° 023-2001-SA · Formatos D3/D4)
              </h4>
              <p className="text-[11px] text-slate-500 dark:text-slate-400">
                Periodo: <b>{psyData.startDate || '—'}</b> al <b>{psyData.endDate || '—'}</b>
              </p>
            </div>
            <div className="flex flex-wrap items-center gap-2">
              <select
                aria-label="Año del balance"
                value={psyYear}
                onChange={(e) => setPsyYear(Number(e.target.value))}
                className="rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-900 px-2.5 py-1.5 font-bold"
              >
                {[currentYear - 1, currentYear, currentYear + 1].map((y) => (
                  <option key={y} value={y}>{y}</option>
                ))}
              </select>
              <select
                aria-label="Trimestre del balance"
                value={psyQuarter}
                onChange={(e) => setPsyQuarter(Number(e.target.value))}
                className="rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-900 px-2.5 py-1.5 font-bold"
              >
                <option value={1}>T1 (Ene – Mar)</option>
                <option value={2}>T2 (Abr – Jun)</option>
                <option value={3}>T3 (Jul – Sep)</option>
                <option value={4}>T4 (Oct – Dic)</option>
              </select>
              <button
                type="button"
                onClick={() =>
                  downloadExcel(
                    `/api/v1/reports/digemid/psychotropic-balance/excel?warehouseId=${warehouseId}&year=${psyYear}&quarter=${psyQuarter}`,
                    `Balance_Trimestral_Psicotropicos_${psyYear}_T${psyQuarter}.xlsx`,
                  )
                }
                className="inline-flex items-center gap-1.5 rounded-lg bg-violet-700 hover:bg-violet-800 text-white font-bold px-3 py-1.5"
              >
                <Download className="w-3.5 h-3.5" /> Exportar Excel D3/D4 (.xlsx)
              </button>
            </div>
          </div>

          <div className="overflow-x-auto">
            <table className="w-full text-left border-collapse">
              <thead>
                <tr className="border-b border-slate-200 dark:border-slate-700 text-slate-500">
                  <th className="py-2 px-2">SKU</th>
                  <th className="py-2 px-2">Sustancia / Medicamento Controlado</th>
                  <th className="py-2 px-2">Unidad</th>
                  <th className="py-2 px-2 text-right">Saldo Inicial</th>
                  <th className="py-2 px-2 text-right">Ingresos</th>
                  <th className="py-2 px-2 text-right">Salidas Ventas</th>
                  <th className="py-2 px-2 text-right">Bajas/Ajustes</th>
                  <th className="py-2 px-2 text-right">Saldo Final</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-200 dark:divide-slate-700">
                {(psyData.balanceRows || []).map((r: any) => (
                  <tr key={r.product_id}>
                    <td className="py-2 px-2 font-mono">{r.sku}</td>
                    <td className="py-2 px-2 font-bold">{r.product_name}</td>
                    <td className="py-2 px-2">{r.base_unit}</td>
                    <td className="py-2 px-2 text-right tabular-nums">{r.initial_balance}</td>
                    <td className="py-2 px-2 text-right tabular-nums text-emerald-700 dark:text-emerald-400">+{r.entries_qty}</td>
                    <td className="py-2 px-2 text-right tabular-nums text-amber-700 dark:text-amber-300">-{r.sales_out_qty}</td>
                    <td className="py-2 px-2 text-right tabular-nums text-red-700 dark:text-red-400">-{r.writeoffs_out_qty}</td>
                    <td className="py-2 px-2 text-right font-extrabold tabular-nums">{r.final_balance}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>

          <div>
            <h5 className="font-bold text-slate-800 dark:text-slate-200 mb-2">
              Anexo de Recetas Retenidas en el Trimestre ({(psyData.prescriptions || []).length})
            </h5>
            <div className="overflow-x-auto max-h-60 overflow-y-auto border border-slate-200 dark:border-slate-700 rounded-lg">
              <table className="w-full text-left border-collapse">
                <thead className="bg-slate-50 dark:bg-slate-900 text-slate-500">
                  <tr>
                    <th className="py-1.5 px-2">Fecha</th>
                    <th className="py-1.5 px-2">Comprobante</th>
                    <th className="py-1.5 px-2">Producto</th>
                    <th className="py-1.5 px-2 text-right">Cant.</th>
                    <th className="py-1.5 px-2">CMP / Médico</th>
                    <th className="py-1.5 px-2">N° Receta</th>
                    <th className="py-1.5 px-2">Paciente</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-200 dark:divide-slate-700">
                  {(psyData.prescriptions || []).map((p: any) => (
                    <tr key={p.id}>
                      <td className="py-1.5 px-2 tabular-nums">{formatDatePE(p.issue_date)}</td>
                      <td className="py-1.5 px-2 font-mono">{p.sale_document}</td>
                      <td className="py-1.5 px-2">{p.product_name}</td>
                      <td className="py-1.5 px-2 text-right tabular-nums">{p.quantity_base}</td>
                      <td className="py-1.5 px-2">{p.cmp_number} · {p.doctor_name}</td>
                      <td className="py-1.5 px-2 font-mono font-bold">{p.prescription_code}</td>
                      <td className="py-1.5 px-2">{p.patient_name}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </div>
        </div>
      )}

      {/* 3. FARMACOVIGILANCIA Y TECNOVIGILANCIA */}
      {tab === 'PHARMACOVIGILANCE' && !sectionError && (
        <div className="bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl p-4 shadow-sm space-y-3">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div>
              <h4 className="font-bold text-slate-900 dark:text-white">
                Farmacovigilancia y Tecnovigilancia (Sistema eReporting — DIGEMID / CENAFyT)
              </h4>
              <p className="text-[11px] text-slate-500 dark:text-slate-400">
                Registro confidencial (solo iniciales de paciente) de sospechas de RAM e incidentes adversos.
              </p>
            </div>
            <div className="flex flex-wrap items-center gap-2">
              <button
                type="button"
                onClick={() =>
                  downloadExcel('/api/v1/reports/digemid/pharmacovigilance/excel', 'Farmacovigilancia_CENAFyT.xlsx')
                }
                className="inline-flex items-center gap-1.5 rounded-lg bg-emerald-700 hover:bg-emerald-800 text-white font-bold px-3 py-1.5"
              >
                <Download className="w-3.5 h-3.5" /> Exportar Excel (.xlsx)
              </button>
              {canWritePharma && (
                <button
                  type="button"
                  onClick={openNewPv}
                  className="inline-flex items-center gap-1.5 rounded-lg bg-brand-600 hover:bg-brand-700 text-white font-bold px-3 py-1.5"
                >
                  <Plus className="w-3.5 h-3.5" /> Nueva Notificación
                </button>
              )}
            </div>
          </div>

          <div className="overflow-x-auto">
            <table className="w-full text-left border-collapse">
              <thead>
                <tr className="border-b border-slate-200 dark:border-slate-700 text-slate-500">
                  <th className="py-2 px-2">Fecha</th>
                  <th className="py-2 px-2">Tipo</th>
                  <th className="py-2 px-2">Iniciales</th>
                  <th className="py-2 px-2">Producto / Dispositivo</th>
                  <th className="py-2 px-2">Gravedad</th>
                  <th className="py-2 px-2">Evento Adverso</th>
                  <th className="py-2 px-2">Cód. eReporting</th>
                  <th className="py-2 px-2">Estado</th>
                  {canWritePharma && <th className="py-2 px-2 text-right">Acción</th>}
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-200 dark:divide-slate-700">
                {pvRows.length === 0 ? (
                  <tr>
                    <td colSpan={9} className="py-8 text-center text-slate-500">
                      No hay notificaciones de farmacovigilancia o tecnovigilancia registradas.
                    </td>
                  </tr>
                ) : (
                  pvRows.map((r) => (
                    <tr key={r.id}>
                      <td className="py-2 px-2 tabular-nums">{formatDatePE(r.event_date)}</td>
                      <td className="py-2 px-2 font-bold">{r.report_type}</td>
                      <td className="py-2 px-2 font-mono">{r.patient_initials}</td>
                      <td className="py-2 px-2 font-semibold">
                        {r.product_name_snapshot}
                        {r.lot_code ? <span className="block text-[10px] text-slate-500 font-mono">Lote: {r.lot_code}</span> : null}
                      </td>
                      <td className="py-2 px-2">
                        <span
                          className={`px-2 py-0.5 rounded font-bold text-[10px] ${
                            r.severity === 'GRAVE'
                              ? 'bg-red-100 text-red-800 dark:bg-red-950/60 dark:text-red-300'
                              : r.severity === 'MODERADA'
                                ? 'bg-amber-100 text-amber-900 dark:bg-amber-950/60 dark:text-amber-300'
                                : 'bg-slate-100 text-slate-700 dark:bg-slate-700 dark:text-slate-200'
                          }`}
                        >
                          {r.severity}
                        </span>
                      </td>
                      <td className="py-2 px-2 max-w-[260px] truncate" title={r.adverse_event_description}>
                        {r.adverse_event_description}
                      </td>
                      <td className="py-2 px-2 font-mono">{r.ereporting_code || '—'}</td>
                      <td className="py-2 px-2">
                        <StatusBadge status={r.status} />
                      </td>
                      {canWritePharma && (
                        <td className="py-2 px-2 text-right">
                          <button
                            type="button"
                            onClick={() => openEditPv(r)}
                            className="inline-flex items-center gap-1 rounded border border-slate-300 dark:border-slate-600 px-2 py-0.5 font-semibold"
                          >
                            <Edit3 className="w-3 h-3" /> Editar
                          </button>
                        </td>
                      )}
                    </tr>
                  ))
                )}
              </tbody>
            </table>
          </div>
        </div>
      )}

      {/* 4. SALDOS DESCARTABLES Y BAJAS */}
      {tab === 'DISPOSALS' && !sectionError && (
        <div className="space-y-3">
          <div className="bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl p-4 shadow-sm space-y-2.5">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div>
                <h4 className="font-bold text-slate-900 dark:text-white">
                  Lotes Vencidos o en Cuarentena Detectados (Almacén #{warehouseId})
                </h4>
                <p className="text-[11px] text-slate-500 dark:text-slate-400">
                  Candidatos a entrega a DIRIS/DIRESA (controlados) o destrucción y baja.
                </p>
              </div>
              <div className="flex items-center gap-2">
                <button
                  type="button"
                  onClick={() =>
                    downloadExcel(
                      `/api/v1/reports/digemid/disposals/excel?warehouseId=${warehouseId}`,
                      'Saldos_Descartables_Bajas_DIRIS.xlsx',
                    )
                  }
                  className="inline-flex items-center gap-1.5 rounded-lg bg-emerald-700 hover:bg-emerald-800 text-white font-bold px-3 py-1.5"
                >
                  <Download className="w-3.5 h-3.5" /> Exportar Excel (.xlsx)
                </button>
                {canWriteDisposal && (
                  <button
                    type="button"
                    onClick={() => openNewDisposal()}
                    className="inline-flex items-center gap-1.5 rounded-lg bg-brand-600 hover:bg-brand-700 text-white font-bold px-3 py-1.5"
                  >
                    <Plus className="w-3.5 h-3.5" /> Registrar Baja Manual
                  </button>
                )}
              </div>
            </div>

            <div className="overflow-x-auto">
              <table className="w-full text-left border-collapse">
                <thead>
                  <tr className="border-b border-slate-200 dark:border-slate-700 text-slate-500">
                    <th className="py-1.5 px-2">SKU</th>
                    <th className="py-1.5 px-2">Producto</th>
                    <th className="py-1.5 px-2">Lote</th>
                    <th className="py-1.5 px-2">Vencimiento</th>
                    <th className="py-1.5 px-2 text-right">Stock Base</th>
                    {canWriteDisposal && <th className="py-1.5 px-2 text-right">Acción</th>}
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-200 dark:divide-slate-700">
                  {(disposalData.candidates || []).length === 0 ? (
                    <tr>
                      <td colSpan={6} className="py-4 text-center text-slate-500">
                        Sin lotes vencidos o en cuarentena con stock pendiente en este almacén.
                      </td>
                    </tr>
                  ) : (
                    (disposalData.candidates || []).map((c: any) => (
                      <tr key={c.lot_id}>
                        <td className="py-1.5 px-2 font-mono">{c.sku}</td>
                        <td className="py-1.5 px-2 font-semibold">
                          {c.product_name} {c.is_controlled ? '(Controlado)' : ''}
                        </td>
                        <td className="py-1.5 px-2 font-mono">{c.lot_code}</td>
                        <td className="py-1.5 px-2 text-red-700 dark:text-red-400 font-bold tabular-nums">
                          {formatDatePE(c.expiration_date)}
                        </td>
                        <td className="py-1.5 px-2 text-right font-bold tabular-nums">{c.stock_base}</td>
                        {canWriteDisposal && (
                          <td className="py-1.5 px-2 text-right">
                            <button
                              type="button"
                              onClick={() => openNewDisposal(c)}
                              className="rounded bg-red-600 hover:bg-red-700 text-white font-bold px-2.5 py-1 text-[11px]"
                            >
                              Registrar Baja
                            </button>
                          </td>
                        )}
                      </tr>
                    ))
                  )}
                </tbody>
              </table>
            </div>
          </div>

          <div className="bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl p-4 shadow-sm space-y-2.5">
            <h4 className="font-bold text-slate-900 dark:text-white">
              Actas de Baja y Entrega de Saldos Descartables ({(disposalData.records || []).length})
            </h4>
            <div className="overflow-x-auto">
              <table className="w-full text-left border-collapse">
                <thead>
                  <tr className="border-b border-slate-200 dark:border-slate-700 text-slate-500">
                    <th className="py-2 px-2">Fecha</th>
                    <th className="py-2 px-2">Tipo</th>
                    <th className="py-2 px-2">Producto / Lote</th>
                    <th className="py-2 px-2 text-right">Cant.</th>
                    <th className="py-2 px-2">N° Acta</th>
                    <th className="py-2 px-2">Entidad</th>
                    <th className="py-2 px-2">Estado</th>
                    {canWriteDisposal && <th className="py-2 px-2 text-right">Acción</th>}
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-200 dark:divide-slate-700">
                  {(disposalData.records || []).map((r: any) => (
                    <tr key={r.id}>
                      <td className="py-2 px-2 tabular-nums">{formatDatePE(r.disposal_date)}</td>
                      <td className="py-2 px-2 font-semibold">{r.disposal_type}</td>
                      <td className="py-2 px-2">
                        <div className="font-bold">{r.product_name}</div>
                        <div className="text-[10px] text-slate-500 font-mono">
                          {r.lot_code_snapshot || 'Sin lote'} · {r.reason}
                        </div>
                      </td>
                      <td className="py-2 px-2 text-right font-bold tabular-nums">{r.quantity_base}</td>
                      <td className="py-2 px-2 font-mono">{r.act_number || '—'}</td>
                      <td className="py-2 px-2">{r.entity_name || '—'}</td>
                      <td className="py-2 px-2">
                        <StatusBadge status={r.status} />
                      </td>
                      {canWriteDisposal && (
                        <td className="py-2 px-2 text-right">
                          <button
                            type="button"
                            onClick={() => openEditDisposal(r)}
                            className="inline-flex items-center gap-1 rounded border border-slate-300 dark:border-slate-600 px-2 py-0.5 font-semibold"
                          >
                            <Edit3 className="w-3 h-3" /> Editar
                          </button>
                        </td>
                      )}
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </div>
        </div>
      )}

      {/* 5. CAMBIOS ADMINISTRATIVOS DIRIS / DIRESA / GERESA */}
      {tab === 'ADMIN_CHANGES' && !sectionError && (
        <div className="bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl p-4 shadow-sm space-y-3">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div>
              <h4 className="font-bold text-slate-900 dark:text-white">
                Comunicaciones de Cambios Administrativos (DIRIS / DIRESA / GERESA)
              </h4>
              <p className="text-[11px] text-slate-500 dark:text-slate-400">
                Cambio o renuncia de Director Técnico (Q.F.), cambio de horario, áreas o cierre temporal/definitivo.
              </p>
            </div>
            <div className="flex items-center gap-2">
              <button
                type="button"
                onClick={() =>
                  downloadExcel('/api/v1/reports/digemid/admin-changes/excel', 'Cambios_Administrativos_DIRIS.xlsx')
                }
                className="inline-flex items-center gap-1.5 rounded-lg bg-emerald-700 hover:bg-emerald-800 text-white font-bold px-3 py-1.5"
              >
                <Download className="w-3.5 h-3.5" /> Exportar Excel (.xlsx)
              </button>
              {canManageReg && (
                <button
                  type="button"
                  onClick={openNewChange}
                  className="inline-flex items-center gap-1.5 rounded-lg bg-brand-600 hover:bg-brand-700 text-white font-bold px-3 py-1.5"
                >
                  <Plus className="w-3.5 h-3.5" /> Nueva Comunicación
                </button>
              )}
            </div>
          </div>

          <div className="overflow-x-auto">
            <table className="w-full text-left border-collapse">
              <thead>
                <tr className="border-b border-slate-200 dark:border-slate-700 text-slate-500">
                  <th className="py-2 px-2">Fecha Efectiva</th>
                  <th className="py-2 px-2">Tipo de Cambio</th>
                  <th className="py-2 px-2">Entidad</th>
                  <th className="py-2 px-2">Expediente</th>
                  <th className="py-2 px-2">Director Técnico (Q.F.)</th>
                  <th className="py-2 px-2">Detalle</th>
                  <th className="py-2 px-2">Estado</th>
                  {canManageReg && <th className="py-2 px-2 text-right">Acción</th>}
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-200 dark:divide-slate-700">
                {adminChanges.length === 0 ? (
                  <tr>
                    <td colSpan={8} className="py-8 text-center text-slate-500">
                      No hay comunicaciones administrativas registradas.
                    </td>
                  </tr>
                ) : (
                  adminChanges.map((c) => (
                    <tr key={c.id}>
                      <td className="py-2 px-2 tabular-nums">{formatDatePE(c.effective_date)}</td>
                      <td className="py-2 px-2 font-bold">{c.change_type}</td>
                      <td className="py-2 px-2">{c.entity_name}</td>
                      <td className="py-2 px-2 font-mono">{c.expedient_number || '—'}</td>
                      <td className="py-2 px-2">
                        {c.qf_name ? `${c.qf_name}${c.qf_cqfp ? ` (CQFP ${c.qf_cqfp})` : ''}` : '—'}
                      </td>
                      <td className="py-2 px-2 max-w-[240px] truncate" title={c.summary}>{c.summary}</td>
                      <td className="py-2 px-2">
                        <StatusBadge status={c.status} />
                      </td>
                      {canManageReg && (
                        <td className="py-2 px-2 text-right">
                          <button
                            type="button"
                            onClick={() => openEditChange(c)}
                            className="inline-flex items-center gap-1 rounded border border-slate-300 dark:border-slate-600 px-2 py-0.5 font-semibold"
                          >
                            <Edit3 className="w-3 h-3" /> Editar
                          </button>
                        </td>
                      )}
                    </tr>
                  ))
                )}
              </tbody>
            </table>
          </div>
        </div>
      )}

      {/* Modal Farmacovigilancia */}
      <Modal
        open={pvModalOpen}
        onClose={() => setPvModalOpen(false)}
        title={editingPv ? 'Editar Notificación eReporting' : 'Nueva Notificación de Farmacovigilancia / Tecnovigilancia'}
        maxWidth="max-w-xl"
      >
        <form onSubmit={handleSavePv} className="space-y-3 text-xs">
          {!editingPv && (
            <>
              <div className="grid grid-cols-3 gap-2">
                <div>
                  <label htmlFor="pv-type" className="block font-semibold mb-1">Tipo *</label>
                  <select
                    id="pv-type"
                    value={pvForm.reportType}
                    onChange={(e) => setPvForm((f) => ({ ...f, reportType: e.target.value }))}
                    className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2 py-1.5"
                  >
                    <option value="SRAM">SRAM (Medicamento)</option>
                    <option value="TECNOVIGILANCIA">Tecnovigilancia (Dispositivo)</option>
                  </select>
                </div>
                <div>
                  <label htmlFor="pv-date" className="block font-semibold mb-1">Fecha Evento *</label>
                  <input
                    id="pv-date"
                    type="date"
                    required
                    value={pvForm.eventDate}
                    onChange={(e) => setPvForm((f) => ({ ...f, eventDate: e.target.value }))}
                    className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2 py-1.5"
                  />
                </div>
                <div>
                  <label htmlFor="pv-initials" className="block font-semibold mb-1">Iniciales Paciente *</label>
                  <input
                    id="pv-initials"
                    required
                    maxLength={20}
                    placeholder="Ej. J.P.R."
                    value={pvForm.patientInitials}
                    onChange={(e) => setPvForm((f) => ({ ...f, patientInitials: e.target.value }))}
                    className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2.5 py-1.5 font-mono"
                  />
                </div>
              </div>

              <div className="grid grid-cols-4 gap-2">
                <div>
                  <label htmlFor="pv-age" className="block font-semibold mb-1">Edad</label>
                  <input
                    id="pv-age"
                    type="number"
                    min={0}
                    max={120}
                    value={pvForm.patientAge}
                    onChange={(e) => setPvForm((f) => ({ ...f, patientAge: e.target.value }))}
                    className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2 py-1.5"
                  />
                </div>
                <div>
                  <label htmlFor="pv-sex" className="block font-semibold mb-1">Sexo</label>
                  <select
                    id="pv-sex"
                    value={pvForm.patientSex}
                    onChange={(e) => setPvForm((f) => ({ ...f, patientSex: e.target.value }))}
                    className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2 py-1.5"
                  >
                    <option value="NO_ESP">No esp.</option>
                    <option value="F">F</option>
                    <option value="M">M</option>
                  </select>
                </div>
                <div className="col-span-2">
                  <label htmlFor="pv-prod" className="block font-semibold mb-1">Producto del Catálogo</label>
                  <select
                    id="pv-prod"
                    value={pvForm.productId}
                    onChange={(e) => {
                      const p = products.find((x) => String(x.id) === e.target.value);
                      setPvForm((f) => ({
                        ...f,
                        productId: e.target.value,
                        productNameSnapshot: p ? p.name : f.productNameSnapshot,
                        sanitaryRegistration: p ? p.sanitaryRegistration : f.sanitaryRegistration,
                      }));
                    }}
                    className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2 py-1.5"
                  >
                    <option value="">-- Otro / Manual --</option>
                    {products.map((p) => (
                      <option key={p.id} value={p.id}>{p.sku} · {p.name}</option>
                    ))}
                  </select>
                </div>
              </div>

              <div className="grid grid-cols-3 gap-2">
                <div className="col-span-2">
                  <label htmlFor="pv-prod-name" className="block font-semibold mb-1">Nombre Producto / Dispositivo *</label>
                  <input
                    id="pv-prod-name"
                    required
                    value={pvForm.productNameSnapshot}
                    onChange={(e) => setPvForm((f) => ({ ...f, productNameSnapshot: e.target.value }))}
                    className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2.5 py-1.5"
                  />
                </div>
                <div>
                  <label htmlFor="pv-lot" className="block font-semibold mb-1">Lote</label>
                  <input
                    id="pv-lot"
                    value={pvForm.lotCode}
                    onChange={(e) => setPvForm((f) => ({ ...f, lotCode: e.target.value }))}
                    className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2.5 py-1.5 font-mono"
                  />
                </div>
              </div>
            </>
          )}

          <div className="grid grid-cols-3 gap-2">
            <div>
              <label htmlFor="pv-sev" className="block font-semibold mb-1">Gravedad *</label>
              <select
                id="pv-sev"
                value={pvForm.severity}
                onChange={(e) => setPvForm((f) => ({ ...f, severity: e.target.value }))}
                className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2 py-1.5"
              >
                <option value="LEVE">LEVE</option>
                <option value="MODERADA">MODERADA</option>
                <option value="GRAVE">GRAVE</option>
              </select>
            </div>
            <div>
              <label htmlFor="pv-er-code" className="block font-semibold mb-1">Cód. eReporting CENAFyT</label>
              <input
                id="pv-er-code"
                value={pvForm.ereportingCode}
                onChange={(e) => setPvForm((f) => ({ ...f, ereportingCode: e.target.value }))}
                placeholder="Ej. CENAFYT-2026-001"
                className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2.5 py-1.5 font-mono"
              />
            </div>
            <div>
              <label htmlFor="pv-status" className="block font-semibold mb-1">Estado *</label>
              <select
                id="pv-status"
                value={pvForm.status}
                onChange={(e) => setPvForm((f) => ({ ...f, status: e.target.value }))}
                className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2 py-1.5"
              >
                <option value="BORRADOR">BORRADOR</option>
                <option value="NOTIFICADO">NOTIFICADO</option>
                <option value="SEGUIMIENTO">SEGUIMIENTO</option>
              </select>
            </div>
          </div>

          <div>
            <label htmlFor="pv-desc" className="block font-semibold mb-1">Descripción de Reacción / Incidente Adverso *</label>
            <textarea
              id="pv-desc"
              rows={2}
              required
              value={pvForm.adverseEventDescription}
              onChange={(e) => setPvForm((f) => ({ ...f, adverseEventDescription: e.target.value }))}
              className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2.5 py-1.5"
            />
          </div>

          <div>
            <label htmlFor="pv-act" className="block font-semibold mb-1">Acción Tomada / Recomendación Q.F.</label>
            <input
              id="pv-act"
              value={pvForm.actionTaken}
              onChange={(e) => setPvForm((f) => ({ ...f, actionTaken: e.target.value }))}
              className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2.5 py-1.5"
            />
          </div>

          <div className="flex justify-end gap-2 pt-2 border-t border-slate-200 dark:border-slate-700">
            <button type="button" onClick={() => setPvModalOpen(false)} className="rounded-lg border px-3 py-1.5 font-semibold">
              Cancelar
            </button>
            <button type="submit" disabled={saving} className="rounded-lg bg-brand-600 text-white font-bold px-4 py-1.5 disabled:opacity-50">
              {saving ? 'Guardando...' : 'Guardar Notificación'}
            </button>
          </div>
        </form>
      </Modal>

      {/* Modal Saldos Descartables y Bajas */}
      <Modal
        open={dispModalOpen}
        onClose={() => setDispModalOpen(false)}
        title={editingDisp ? 'Actualizar Acta de Baja / Saldo Descartable' : 'Registrar Baja o Saldo Descartable'}
        maxWidth="max-w-lg"
      >
        <form onSubmit={handleSaveDisposal} className="space-y-3 text-xs">
          {!editingDisp && (
            <>
              <div className="grid grid-cols-2 gap-2">
                <div>
                  <label htmlFor="disp-type" className="block font-semibold mb-1">Tipo de Baja *</label>
                  <select
                    id="disp-type"
                    value={dispForm.disposalType}
                    onChange={(e) => setDispForm((f) => ({ ...f, disposalType: e.target.value }))}
                    className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2 py-1.5"
                  >
                    <option value="DESTRUCCION_VENCIDO">Destrucción por Vencimiento</option>
                    <option value="CONTROLADO_ENTREGA_DIRIS">Entrega de Controlados a DIRIS/DIRESA</option>
                    <option value="DETERIORO_MERMA">Deterioro / Merma</option>
                    <option value="BAJA_PRODUCTO">Comunicación de Baja de Producto</option>
                  </select>
                </div>
                <div>
                  <label htmlFor="disp-qty" className="block font-semibold mb-1">Cantidad (Unidades Base) *</label>
                  <input
                    id="disp-qty"
                    type="number"
                    min={1}
                    required
                    value={dispForm.quantityBase}
                    onChange={(e) => setDispForm((f) => ({ ...f, quantityBase: e.target.value }))}
                    className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2.5 py-1.5 font-bold"
                  />
                </div>
              </div>

              <div>
                <label htmlFor="disp-prod" className="block font-semibold mb-1">Producto *</label>
                <select
                  id="disp-prod"
                  required
                  value={dispForm.productId}
                  onChange={(e) => setDispForm((f) => ({ ...f, productId: e.target.value }))}
                  className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2 py-1.5"
                >
                  <option value="">-- Seleccione producto --</option>
                  {products.map((p) => (
                    <option key={p.id} value={p.id}>{p.sku} · {p.name}</option>
                  ))}
                </select>
              </div>

              <div>
                <label htmlFor="disp-reason" className="block font-semibold mb-1">Motivo / Sustento *</label>
                <input
                  id="disp-reason"
                  required
                  value={dispForm.reason}
                  onChange={(e) => setDispForm((f) => ({ ...f, reason: e.target.value }))}
                  className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2.5 py-1.5"
                />
              </div>
            </>
          )}

          <div className="grid grid-cols-3 gap-2">
            <div>
              <label htmlFor="disp-act" className="block font-semibold mb-1">N° Acta / Oficio</label>
              <input
                id="disp-act"
                value={dispForm.actNumber}
                onChange={(e) => setDispForm((f) => ({ ...f, actNumber: e.target.value }))}
                placeholder="ACTA-2026-01"
                className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2 py-1.5 font-mono"
              />
            </div>
            <div>
              <label htmlFor="disp-entity" className="block font-semibold mb-1">Entidad</label>
              <input
                id="disp-entity"
                value={dispForm.entityName}
                onChange={(e) => setDispForm((f) => ({ ...f, entityName: e.target.value }))}
                className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2 py-1.5"
              />
            </div>
            <div>
              <label htmlFor="disp-status" className="block font-semibold mb-1">Estado</label>
              <select
                id="disp-status"
                value={dispForm.status}
                onChange={(e) => setDispForm((f) => ({ ...f, status: e.target.value }))}
                className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2 py-1.5"
              >
                <option value="PENDIENTE">PENDIENTE</option>
                <option value="ENTREGADO_DIRIS">ENTREGADO_DIRIS</option>
                <option value="DESTRUIDO">DESTRUIDO</option>
              </select>
            </div>
          </div>

          {!editingDisp && dispForm.lotId && (
            <label className="inline-flex items-center gap-2 font-semibold cursor-pointer">
              <input
                type="checkbox"
                checked={dispForm.deductStock}
                onChange={(e) => setDispForm((f) => ({ ...f, deductStock: e.target.checked }))}
              />
              Descontar unidades del lote en Kardex (requiere PIN de supervisor)
            </label>
          )}

          {!editingDisp && dispForm.deductStock && (
            <div>
              <label htmlFor="disp-pin" className="block font-bold mb-1 flex items-center gap-1">
                <Lock className="w-3.5 h-3.5 text-brand-600" /> PIN de supervisor *
              </label>
              <input
                id="disp-pin"
                type="password"
                required
                value={dispForm.supervisorPin}
                onChange={(e) => setDispForm((f) => ({ ...f, supervisorPin: e.target.value }))}
                placeholder="PIN de supervisor"
                className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2.5 py-1.5 font-mono"
              />
            </div>
          )}

          <div className="flex justify-end gap-2 pt-2 border-t border-slate-200 dark:border-slate-700">
            <button type="button" onClick={() => setDispModalOpen(false)} className="rounded-lg border px-3 py-1.5 font-semibold">
              Cancelar
            </button>
            <button type="submit" disabled={saving} className="rounded-lg bg-brand-600 text-white font-bold px-4 py-1.5 disabled:opacity-50">
              {saving ? 'Guardando...' : 'Guardar Acta'}
            </button>
          </div>
        </form>
      </Modal>

      {/* Modal Cambios Administrativos */}
      <Modal
        open={changeModalOpen}
        onClose={() => setChangeModalOpen(false)}
        title={editingChange ? 'Actualizar Comunicación Administrativa' : 'Registrar Cambio Administrativo (DIRIS / DIRESA / GERESA)'}
        maxWidth="max-w-lg"
      >
        <form onSubmit={handleSaveChange} className="space-y-3 text-xs">
          {!editingChange && (
            <>
              <div className="grid grid-cols-2 gap-2">
                <div>
                  <label htmlFor="ch-type" className="block font-semibold mb-1">Tipo de Cambio *</label>
                  <select
                    id="ch-type"
                    value={changeForm.changeType}
                    onChange={(e) => setChangeForm((f) => ({ ...f, changeType: e.target.value }))}
                    className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2 py-1.5"
                  >
                    <option value="CAMBIO_DIRECTOR_TECNICO">Cambio de Director Técnico (Q.F.)</option>
                    <option value="RENUNCIA_DIRECTOR_TECNICO">Renuncia de Director Técnico</option>
                    <option value="CAMBIO_HORARIO">Cambio de Horario de Atención</option>
                    <option value="MODIFICACION_AREAS">Modificación de Áreas</option>
                    <option value="CIERRE_TEMPORAL">Cierre Temporal</option>
                    <option value="CIERRE_DEFINITIVO">Cierre Definitivo</option>
                    <option value="OTRO">Otro</option>
                  </select>
                </div>
                <div>
                  <label htmlFor="ch-date" className="block font-semibold mb-1">Fecha Efectiva *</label>
                  <input
                    id="ch-date"
                    type="date"
                    required
                    value={changeForm.effectiveDate}
                    onChange={(e) => setChangeForm((f) => ({ ...f, effectiveDate: e.target.value }))}
                    className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2 py-1.5"
                  />
                </div>
              </div>

              <div className="grid grid-cols-2 gap-2">
                <div>
                  <label htmlFor="ch-entity" className="block font-semibold mb-1">Entidad (DIRIS / DIRESA / GERESA) *</label>
                  <input
                    id="ch-entity"
                    required
                    value={changeForm.entityName}
                    onChange={(e) => setChangeForm((f) => ({ ...f, entityName: e.target.value }))}
                    className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2.5 py-1.5"
                  />
                </div>
                <div>
                  <label htmlFor="ch-qf" className="block font-semibold mb-1">Nombre Q.F. (si aplica)</label>
                  <input
                    id="ch-qf"
                    value={changeForm.qfName}
                    onChange={(e) => setChangeForm((f) => ({ ...f, qfName: e.target.value }))}
                    className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2.5 py-1.5"
                  />
                </div>
              </div>
            </>
          )}

          <div className="grid grid-cols-3 gap-2">
            {!editingChange && (
              <div>
                <label htmlFor="ch-cqfp" className="block font-semibold mb-1">CQFP</label>
                <input
                  id="ch-cqfp"
                  value={changeForm.qfCqfp}
                  onChange={(e) => setChangeForm((f) => ({ ...f, qfCqfp: e.target.value }))}
                  className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2.5 py-1.5 font-mono"
                />
              </div>
            )}
            <div>
              <label htmlFor="ch-exp" className="block font-semibold mb-1">N° Expediente</label>
              <input
                id="ch-exp"
                value={changeForm.expedientNumber}
                onChange={(e) => setChangeForm((f) => ({ ...f, expedientNumber: e.target.value }))}
                className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2.5 py-1.5 font-mono"
              />
            </div>
            <div>
              <label htmlFor="ch-status" className="block font-semibold mb-1">Estado *</label>
              <select
                id="ch-status"
                value={changeForm.status}
                onChange={(e) => setChangeForm((f) => ({ ...f, status: e.target.value }))}
                className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2 py-1.5"
              >
                <option value="PENDIENTE">PENDIENTE</option>
                <option value="PRESENTADO">PRESENTADO</option>
                <option value="APROBADO">APROBADO</option>
              </select>
            </div>
          </div>

          <div>
            <label htmlFor="ch-summary" className="block font-semibold mb-1">Detalle / Sustento *</label>
            <textarea
              id="ch-summary"
              rows={2}
              required
              value={changeForm.summary}
              onChange={(e) => setChangeForm((f) => ({ ...f, summary: e.target.value }))}
              className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2.5 py-1.5"
            />
          </div>

          <div className="flex justify-end gap-2 pt-2 border-t border-slate-200 dark:border-slate-700">
            <button type="button" onClick={() => setChangeModalOpen(false)} className="rounded-lg border px-3 py-1.5 font-semibold">
              Cancelar
            </button>
            <button type="submit" disabled={saving} className="rounded-lg bg-brand-600 text-white font-bold px-4 py-1.5 disabled:opacity-50">
              {saving ? 'Guardando...' : 'Guardar Comunicación'}
            </button>
          </div>
        </form>
      </Modal>
    </div>
  );
}
