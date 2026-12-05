import React, { useCallback, useEffect, useState } from 'react';
import { CheckCircle2, FileKey2, Lock, ShieldAlert, Trash2, Upload } from 'lucide-react';
import { formatDatePE, Modal } from '../../../components/ui/DesignSystem';
import { useAppShared } from '../../../core/context/AppSharedContext';
import { parseJsonSafe } from '../../../core/utils/uuid';

export default function SunatAdminPanel() {
  const { currentUser, notify, broadcastDataChange } = useAppShared();
  const branchId = currentUser?.branchId ?? 1;

  const [config, setConfig] = useState<any | null>(null);
  const [billingMode, setBillingMode] = useState<string>('SIMULATED');
  const [endpointUrl, setEndpointUrl] = useState<string>('');
  const [solUser, setSolUser] = useState<string>('');
  const [solPassword, setSolPassword] = useState<string>('');
  const [certSource, setCertSource] = useState<'DB_ENCRYPTED' | 'ENV_FILE'>('DB_ENCRYPTED');
  const [configPin, setConfigPin] = useState<string>('');
  const [savingConfig, setSavingConfig] = useState<boolean>(false);

  const [certFile, setCertFile] = useState<File | null>(null);
  const [certPassword, setCertPassword] = useState<string>('');
  const [certPin, setCertPin] = useState<string>('');
  const [uploadingCert, setUploadingCert] = useState<boolean>(false);
  const [deleteCertModalOpen, setDeleteCertModalOpen] = useState<boolean>(false);
  const [deleteCertPin, setDeleteCertPin] = useState<string>('');
  const [deletingCert, setDeletingCert] = useState<boolean>(false);

  const loadConfig = useCallback(async () => {
    try {
      const res = await fetch(`/api/v1/admin/sunat-config?branchId=${branchId}`);
      if (!res.ok) return;
      const data = await res.json();
      setConfig(data);
      setBillingMode(data.billingMode || 'SIMULATED');
      setEndpointUrl(data.endpointUrl || data.defaultBetaUrl || '');
      setSolUser(data.solUser || '');
      setCertSource(data.certSource === 'ENV_FILE' ? 'ENV_FILE' : 'DB_ENCRYPTED');
    } catch {
      notify('err', 'No se pudo cargar la configuración de facturación SUNAT.');
    }
  }, [branchId, notify]);

  useEffect(() => {
    loadConfig();
  }, [loadConfig]);

  const handleSaveConfig = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!configPin.trim()) {
      notify('err', 'Ingrese su PIN de Supervisor para guardar cambios SUNAT.');
      return;
    }
    setSavingConfig(true);
    try {
      const res = await fetch('/api/v1/admin/sunat-config', {
        method: 'PUT',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          branchId,
          billingMode,
          endpointUrl: endpointUrl.trim(),
          solUser: solUser.trim(),
          solPassword: solPassword.trim() || null,
          certSource,
          supervisorPin: configPin.trim(),
        }),
      });
      const data = await parseJsonSafe(res);
      if (!res.ok) {
        notify('err', data.message || 'No se pudo actualizar la configuración SUNAT.');
        return;
      }
      setConfig(data);
      setSolPassword('');
      setConfigPin('');
      broadcastDataChange();
      notify('ok', `Ambiente de facturación actualizado a ${data.billingMode}.`);
    } catch {
      notify('err', 'Error de conexión al guardar configuración SUNAT.');
    } finally {
      setSavingConfig(false);
    }
  };

  const handleUploadCertificate = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!certFile || !certPassword.trim() || !certPin.trim()) {
      notify('err', 'Seleccione archivo .p12/.pfx, ingrese contraseña del certificado y PIN.');
      return;
    }
    setUploadingCert(true);
    try {
      const fd = new FormData();
      fd.append('file', certFile);
      fd.append('certPassword', certPassword);
      fd.append('supervisorPin', certPin.trim());
      const res = await fetch(`/api/v1/admin/sunat-config/certificate?branchId=${branchId}`, {
        method: 'POST',
        body: fd,
      });
      const data = await parseJsonSafe(res);
      if (!res.ok) {
        notify('err', data.message || 'No se pudo validar o almacenar el certificado.');
        return;
      }
      setConfig(data);
      setCertFile(null);
      setCertPassword('');
      setCertPin('');
      notify('ok', `Certificado PKCS#12 validado y cifrado en AES-256-GCM (${data.certFilename}).`);
    } catch {
      notify('err', 'Error de red al subir certificado digital.');
    } finally {
      setUploadingCert(false);
    }
  };

  const handleConfirmDeleteCertificate = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!deleteCertPin.trim()) return;
    setDeletingCert(true);
    try {
      const res = await fetch('/api/v1/admin/sunat-config/certificate', {
        method: 'DELETE',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ branchId, supervisorPin: deleteCertPin.trim() }),
      });
      const data = await parseJsonSafe(res);
      if (!res.ok) {
        notify('err', data?.message || 'No se pudo eliminar el certificado.');
        return;
      }
      setConfig(data);
      setDeleteCertModalOpen(false);
      setDeleteCertPin('');
      notify('ok', 'Certificado digital eliminado de base de datos.');
    } catch {
      notify('err', 'Error al eliminar certificado.');
    } finally {
      setDeletingCert(false);
    }
  };

  return (
    <div className="grid grid-cols-1 lg:grid-cols-12 gap-4 text-xs">
      <section className="lg:col-span-7 rounded-xl border border-[var(--surface-border)] bg-white dark:bg-slate-900 p-4 space-y-3">
        <div className="flex items-center justify-between border-b border-[var(--surface-border)] pb-2">
          <div>
            <h3 className="text-sm font-extrabold text-slate-900 dark:text-white flex items-center gap-1.5">
              <FileKey2 className="w-4 h-4 text-brand-600" />
              Ambiente de Facturación Electrónica (Prueba / Producción SUNAT-OSE)
            </h3>
            <p className="text-[11px] text-slate-500">
              Las credenciales SOL y llaves privadas nunca regresan al navegador; toda modificación exige PIN y se audita.
            </p>
          </div>
          <span
            className={`px-2.5 py-1 rounded-full text-[10px] font-extrabold ${
              billingMode === 'SUNAT_PROD' || billingMode === 'OSE_PROD'
                ? 'bg-emerald-100 text-emerald-800 border border-emerald-300'
                : billingMode === 'SUNAT_BETA'
                ? 'bg-amber-100 text-amber-800 border border-amber-300'
                : 'bg-slate-100 text-slate-700 border border-slate-300'
            }`}
          >
            {billingMode}
          </span>
        </div>

        <form onSubmit={handleSaveConfig} className="space-y-3">
          <div>
            <label className="block font-bold mb-1">Modo de Transmisión Activo</label>
            <div className="grid grid-cols-2 sm:grid-cols-4 gap-2">
              {[
                { key: 'SIMULATED', label: 'Simulado Local', url: config?.defaultBetaUrl },
                { key: 'SUNAT_BETA', label: 'SUNAT Beta (Pruebas)', url: config?.defaultBetaUrl },
                { key: 'SUNAT_PROD', label: 'SUNAT Producción', url: config?.defaultProdUrl },
                { key: 'OSE_PROD', label: 'OSE Producción', url: endpointUrl },
              ].map((m) => (
                <button
                  key={m.key}
                  type="button"
                  onClick={() => {
                    setBillingMode(m.key);
                    if (m.url) setEndpointUrl(m.url);
                  }}
                  className={`p-2 rounded-lg border text-left font-bold transition-colors ${
                    billingMode === m.key
                      ? 'border-brand-600 bg-brand-50 dark:bg-brand-950/50 text-brand-800 dark:text-brand-200'
                      : 'border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-800'
                  }`}
                >
                  {m.label}
                </button>
              ))}
            </div>
          </div>

          <div>
            <label className="block font-bold mb-1">Endpoint SOAP SUNAT / OSE</label>
            <input
              value={endpointUrl}
              onChange={(e) => setEndpointUrl(e.target.value)}
              placeholder="https://e-beta.sunat.gob.pe/ol-ti-itcpfegem-beta/billService"
              className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-800 px-3 py-1.5 font-mono"
            />
          </div>

          <div className="grid grid-cols-1 sm:grid-cols-2 gap-2.5">
            <div>
              <label className="block font-bold mb-1">Usuario Secundario SOL</label>
              <input
                value={solUser}
                onChange={(e) => setSolUser(e.target.value)}
                placeholder="Ej. MODDATOS o FACTURADOR01"
                className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-800 px-3 py-1.5 font-mono"
              />
            </div>
            <div>
              <label className="block font-bold mb-1">
                Clave SOL{' '}
                {config?.hasSolPassword && (
                  <span className="text-emerald-600 font-normal">(cifrada en servidor)</span>
                )}
              </label>
              <input
                type="password"
                value={solPassword}
                onChange={(e) => setSolPassword(e.target.value)}
                placeholder={config?.hasSolPassword ? 'Dejar vacío para conservar actual' : 'Ingresar clave SOL'}
                className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-800 px-3 py-1.5 font-mono"
              />
            </div>
          </div>

          <div>
            <label className="block font-bold mb-1">Custodia del Certificado Digital (CDT)</label>
            <div className="grid grid-cols-1 sm:grid-cols-2 gap-2">
              <label className="flex items-start gap-2 p-2.5 rounded-lg border border-slate-300 dark:border-slate-700 cursor-pointer">
                <input
                  type="radio"
                  name="certSource"
                  checked={certSource === 'DB_ENCRYPTED'}
                  onChange={() => setCertSource('DB_ENCRYPTED')}
                />
                <div>
                  <div className="font-bold">Cifrado en BD (AES-256-GCM)</div>
                  <div className="text-[10px] text-slate-500">Subida protegida de archivo .p12/.pfx cifrado con APP_CRYPTO_KEY.</div>
                </div>
              </label>
              <label className="flex items-start gap-2 p-2.5 rounded-lg border border-slate-300 dark:border-slate-700 cursor-pointer">
                <input
                  type="radio"
                  name="certSource"
                  checked={certSource === 'ENV_FILE'}
                  onChange={() => setCertSource('ENV_FILE')}
                />
                <div>
                  <div className="font-bold">
                    Secret Volume Servidor (Recomendado)
                  </div>
                  <div className="text-[10px] text-slate-500">
                    Lee <code>SUNAT_CERT_PATH</code> sin pasar por HTTP ({config?.envCertConfigured ? 'Detectado' : 'No montado'}).
                  </div>
                </div>
              </label>
            </div>
          </div>

          <div className="flex flex-wrap items-end justify-between gap-2 pt-2 border-t border-slate-200 dark:border-slate-800">
            <div className="w-56">
              <label className="font-bold flex items-center gap-1 mb-1">
                <Lock className="w-3.5 h-3.5 text-brand-600" /> PIN de Supervisor *
              </label>
              <input
                type="password"
                required
                value={configPin}
                onChange={(e) => setConfigPin(e.target.value)}
                placeholder="PIN autorización"
                className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-800 px-3 py-1.5 font-mono"
              />
            </div>
            <button
              type="submit"
              disabled={savingConfig}
              className="rounded-lg bg-brand-600 hover:bg-brand-700 text-white font-bold px-4 py-2 disabled:opacity-50"
            >
              {savingConfig ? 'Guardando...' : 'Guardar Configuración SUNAT'}
            </button>
          </div>
        </form>
      </section>

      <section className="lg:col-span-5 rounded-xl border border-[var(--surface-border)] bg-white dark:bg-slate-900 p-4 space-y-3">
        <h3 className="text-sm font-extrabold text-slate-900 dark:text-white flex items-center gap-1.5 border-b border-[var(--surface-border)] pb-2">
          <Upload className="w-4 h-4 text-emerald-600" />
          Certificado Digital PKCS#12 (.p12 / .pfx)
        </h3>

        {config?.hasCertificate ? (
          <div className="p-3 rounded-lg bg-emerald-50 dark:bg-emerald-950/40 border border-emerald-300 dark:border-emerald-700 space-y-1.5">
            <div className="flex items-center justify-between">
              <span className="font-bold text-emerald-800 dark:text-emerald-300 flex items-center gap-1">
                <CheckCircle2 className="w-4 h-4" /> {config.certFilename}
              </span>
              <button
                type="button"
                onClick={() => {
                  setDeleteCertPin('');
                  setDeleteCertModalOpen(true);
                }}
                className="inline-flex items-center gap-1 text-[11px] font-bold text-rose-700 dark:text-rose-400 hover:underline"
              >
                <Trash2 className="w-3 h-3" aria-hidden="true" /> Eliminar
              </button>
            </div>
            <div className="text-[11px] text-slate-700 dark:text-slate-300 break-all">
              <b>Titular:</b> {config.certSubject}
            </div>
            <div className="text-[11px] text-slate-600 dark:text-slate-400">
              <b>Vigencia:</b> {formatDatePE(config.certValidFrom)} → {formatDatePE(config.certValidTo)}
            </div>
            <div className="text-[10px] font-mono text-slate-500 break-all">
              SHA-256: {config.certThumbprintSha256}
            </div>
          </div>
        ) : (
          <div className="p-3 rounded-lg bg-amber-50 dark:bg-amber-950/40 border border-amber-300 dark:border-amber-700 flex items-start gap-2 text-amber-900 dark:text-amber-200">
            <ShieldAlert className="w-4 h-4 shrink-0 mt-0.5" />
            <span>
              No hay certificado PKCS#12 cargado en base de datos. Suba su archivo .p12/.pfx o monte el secreto por volumen con ENV_FILE.
            </span>
          </div>
        )}

        <form onSubmit={handleUploadCertificate} className="space-y-2.5 pt-1">
          <div>
            <label className="block font-bold mb-1">Archivo PKCS#12 (.p12 o .pfx, máx. 512 KB)</label>
            <input
              type="file"
              accept=".p12,.pfx,application/x-pkcs12"
              onChange={(e) => setCertFile(e.target.files?.[0] || null)}
              className="w-full text-[11px] file:mr-2 file:rounded-lg file:border-0 file:bg-slate-100 file:px-3 file:py-1.5 file:font-bold"
            />
          </div>
          <div>
            <label className="block font-bold mb-1">Contraseña del Certificado *</label>
            <input
              type="password"
              required
              value={certPassword}
              onChange={(e) => setCertPassword(e.target.value)}
              placeholder="Contraseña de exportación .p12"
              className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-800 px-3 py-1.5 font-mono"
            />
          </div>
          <div>
            <label className="block font-bold mb-1">PIN de Supervisor *</label>
            <input
              type="password"
              required
              value={certPin}
              onChange={(e) => setCertPin(e.target.value)}
              placeholder="PIN autorización"
              className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-800 px-3 py-1.5 font-mono"
            />
          </div>
          <button
            type="submit"
            disabled={uploadingCert}
            className="w-full rounded-lg bg-brand-600 hover:bg-brand-700 text-white font-bold py-2 disabled:opacity-50"
          >
            {uploadingCert ? 'Validando y Cifrando...' : 'Validar y Subir Certificado Cifrado'}
          </button>
        </form>
      </section>

      <Modal
        open={deleteCertModalOpen}
        onClose={() => setDeleteCertModalOpen(false)}
        title="Eliminar Certificado Digital Almacenado"
        subtitle="Esta acción elimina el archivo PKCS#12 cifrado de la base de datos"
        maxWidth="max-w-sm"
      >
        <form onSubmit={handleConfirmDeleteCertificate} className="space-y-3 text-xs">
          <div>
            <label htmlFor="delete-cert-pin" className="block font-bold mb-1">
              <Lock className="w-3.5 h-3.5 inline mr-1 text-red-600" aria-hidden="true" />
              PIN de Supervisor *
            </label>
            <input
              id="delete-cert-pin"
              type="password"
              required
              autoFocus
              value={deleteCertPin}
              onChange={(e) => setDeleteCertPin(e.target.value)}
              placeholder="PIN autorización"
              className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-800 px-3 py-2 font-mono"
            />
          </div>
          <div className="flex justify-end gap-2 pt-2 border-t border-slate-200 dark:border-slate-700">
            <button
              type="button"
              onClick={() => setDeleteCertModalOpen(false)}
              className="rounded-lg border border-slate-300 dark:border-slate-700 px-3 py-1.5 font-semibold"
            >
              Cancelar
            </button>
            <button
              type="submit"
              disabled={deletingCert}
              className="rounded-lg bg-red-600 hover:bg-red-700 text-white font-bold px-4 py-1.5 disabled:opacity-50"
            >
              {deletingCert ? 'Eliminando...' : 'Eliminar Certificado'}
            </button>
          </div>
        </form>
      </Modal>
    </div>
  );
}
