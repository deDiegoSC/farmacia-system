import React, { useEffect, useRef, useState } from 'react';
import {
  Check,
  Image as ImageIcon,
  Keyboard,
  Link2,
  Moon,
  Palette,
  RotateCcw,
  ShieldCheck,
  Sliders,
  Sparkles,
  Sun,
  Trash2,
  Upload,
} from 'lucide-react';
import { useAppShared } from '../../core/context/AppSharedContext';
import { MdiModuleProps } from '../../core/mdi/types';
import {
  BackgroundType,
  compressImageFileToDataUrl,
  PatternId,
  THEME_PRESETS,
} from '../../core/theme/userAppearance';
import PharmaMastersPanel from '../catalog/PharmaMastersPanel';
import CompanyBranchAdminPanel from './components/CompanyBranchAdminPanel';
import MyProfilePanel from './components/MyProfilePanel';
import RegistersSeriesAdminPanel from './components/RegistersSeriesAdminPanel';
import SunatAdminPanel from './components/SunatAdminPanel';
import SuppliersAdminPanel from './components/SuppliersAdminPanel';
import UsersAdminPanel from './components/UsersAdminPanel';

type SettingsTab = 'APPEARANCE' | 'PROFILE' | 'MASTERS' | 'COMPANY' | 'SUNAT' | 'SUPPLIERS' | 'REGISTERS' | 'USERS';

const PATTERNS: Array<{ id: PatternId; name: string; desc: string; previewClass: string }> = [
  {
    id: 'clinical-dots',
    name: 'Puntos clínicos',
    desc: 'Trama punteada discreta',
    previewClass: 'bg-pattern-clinical-dots',
  },
  {
    id: 'soft-grid',
    name: 'Cuadrícula suave',
    desc: 'Líneas técnicas muy finas',
    previewClass: 'bg-pattern-soft-grid',
  },
  {
    id: 'warm-gradient',
    name: 'Resplandor del tema',
    desc: 'Tinte ambiental sutil',
    previewClass: 'bg-pattern-warm-gradient',
  },
];

export default function SettingsModule({ params }: MdiModuleProps) {
  const {
    appearance,
    updateAppearance,
    resetAppearance,
    darkMode,
    setDarkMode,
    currentUser,
    hasPermission,
    notify,
  } = useAppShared();
  const isAdmin = hasPermission('USERS_ADMIN');
  const canManageMasters = hasPermission('CATALOG_WRITE') || isAdmin;
  const [activeTab, setActiveTab] = useState<SettingsTab>(() => {
    const req = String(params?.initialTab || '');
    if (req === 'PROFILE') return 'PROFILE';
    if (canManageMasters && req === 'MASTERS') return 'MASTERS';
    if (isAdmin && (req === 'COMPANY' || req === 'SUNAT' || req === 'SUPPLIERS' || req === 'REGISTERS' || req === 'USERS')) {
      return req;
    }
    return 'APPEARANCE';
  });

  useEffect(() => {
    const req = String(params?.initialTab || '');
    if (req === 'PROFILE' || req === 'APPEARANCE') {
      setActiveTab(req);
    } else if (canManageMasters && req === 'MASTERS') {
      setActiveTab('MASTERS');
    } else if (isAdmin && (req === 'COMPANY' || req === 'SUNAT' || req === 'SUPPLIERS' || req === 'REGISTERS' || req === 'USERS')) {
      setActiveTab(req);
    }
  }, [params?.initialTab, params?._navTs, isAdmin, canManageMasters]);

  const fileInputRef = useRef<HTMLInputElement>(null);
  const [urlDraft, setUrlDraft] = useState<string>(
    appearance.backgroundImageUrl.startsWith('http') ? appearance.backgroundImageUrl : '',
  );
  const [uploading, setUploading] = useState<boolean>(false);

  const handleUploadImage = async (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    if (!file) return;
    if (!file.type.startsWith('image/')) {
      notify('err', 'Seleccione un archivo de imagen válido (JPG, PNG o WebP).');
      return;
    }
    setUploading(true);
    try {
      const dataUrl = await compressImageFileToDataUrl(file);
      updateAppearance({
        backgroundType: 'image',
        backgroundImageUrl: dataUrl,
      });
      notify('ok', `Imagen "${file.name}" aplicada como fondo de escritorio.`);
    } catch (err: any) {
      notify('err', err?.message || 'No se pudo procesar la imagen.');
    } finally {
      setUploading(false);
      if (fileInputRef.current) fileInputRef.current.value = '';
    }
  };

  const handleApplyUrl = (e: React.FormEvent) => {
    e.preventDefault();
    const clean = urlDraft.trim();
    if (!clean) {
      notify('err', 'Pegue una URL de imagen válida (https://...).');
      return;
    }
    updateAppearance({
      backgroundType: 'image',
      backgroundImageUrl: clean,
    });
    notify('ok', 'URL de imagen aplicada al fondo del escritorio MDI.');
  };

  const activePatternClass =
    appearance.backgroundType === 'pattern' ? `bg-pattern-${appearance.patternId}` : '';

  return (
    <div className="h-full overflow-y-auto p-4 bg-transparent">
      <div className="max-w-6xl mx-auto space-y-4">
        {/* Cabecera */}
        <div className="flex flex-wrap items-center justify-between gap-3 pb-3 border-b border-[var(--surface-border)]">
          <div>
            <h2 className="text-base font-extrabold text-slate-900 dark:text-white flex items-center gap-2">
              <Palette className="w-5 h-5 text-brand-600" />
              Personalización de Apariencia y Preferencias de Usuario
            </h2>
            <p className="text-xs text-slate-500 dark:text-slate-400 mt-0.5">
              Los cambios se guardan automáticamente para{' '}
              <span className="font-mono font-semibold text-slate-800 dark:text-slate-200">
                {currentUser?.username || 'usuario'}
              </span>{' '}
              y se aplican en vivo a todo el escritorio MDI.
            </p>
          </div>
          <button
            type="button"
            onClick={resetAppearance}
            className="px-3 py-1.5 rounded-lg border border-[var(--surface-border)] bg-white dark:bg-slate-800 hover:bg-[var(--surface-tint)] text-xs font-semibold text-slate-700 dark:text-slate-200 flex items-center gap-1.5 transition-colors"
          >
            <RotateCcw className="w-3.5 h-3.5" /> Restablecer por defecto
          </button>
        </div>

        <div className="flex flex-wrap gap-2">
          {(
            [
              { key: 'APPEARANCE', label: 'Apariencia y Preferencias', visible: true },
              { key: 'PROFILE', label: 'Mi Perfil y Contraseña', visible: true },
              { key: 'MASTERS', label: 'Maestros Farmacéuticos', visible: canManageMasters },
              { key: 'COMPANY', label: 'Datos de la Empresa', visible: isAdmin },
              { key: 'SUNAT', label: 'Facturación SUNAT & Certificado', visible: isAdmin },
              { key: 'SUPPLIERS', label: 'Proveedores', visible: isAdmin },
              { key: 'REGISTERS', label: 'Cajas y Series', visible: isAdmin },
              { key: 'USERS', label: 'Usuarios y Roles', visible: isAdmin },
            ] as const
          )
            .filter((t) => t.visible)
            .map((t) => (
              <button
                key={t.key}
                type="button"
                onClick={() => setActiveTab(t.key)}
                className={`px-3 py-1.5 rounded-lg text-xs font-bold border transition-colors ${
                  activeTab === t.key
                    ? 'bg-brand-600 text-white border-brand-600'
                    : 'bg-white dark:bg-slate-900 border-[var(--surface-border)] text-slate-700 dark:text-slate-200 hover:bg-[var(--surface-tint)]'
                }`}
              >
                {t.label}
              </button>
            ))}
        </div>

        {activeTab === 'PROFILE' && <MyProfilePanel />}
        {canManageMasters && activeTab === 'MASTERS' && <PharmaMastersPanel />}
        {isAdmin && activeTab === 'COMPANY' && <CompanyBranchAdminPanel />}
        {isAdmin && activeTab === 'SUNAT' && <SunatAdminPanel />}
        {isAdmin && activeTab === 'SUPPLIERS' && <SuppliersAdminPanel />}
        {isAdmin && activeTab === 'REGISTERS' && <RegistersSeriesAdminPanel />}
        {isAdmin && activeTab === 'USERS' && <UsersAdminPanel />}

        {activeTab === 'APPEARANCE' && (
        <div className="grid grid-cols-1 lg:grid-cols-12 gap-4">
          {/* COLUMNA IZQUIERDA: Color + Fondo con imagen */}
          <div className="lg:col-span-7 space-y-4">
            {/* 1. PALETA DE COLOR */}
            <section className="rounded-xl border border-[var(--surface-border)] bg-white dark:bg-slate-900 p-4 space-y-3.5">
              <div className="flex items-center justify-between">
                <h3 className="text-xs font-extrabold uppercase tracking-wide text-slate-700 dark:text-slate-200 flex items-center gap-1.5">
                  <Sparkles className="w-4 h-4 text-brand-600" />
                  1. Color de Marca y Estilo Clínico
                </h3>
                <div className="inline-flex rounded-lg border border-[var(--surface-border)] bg-[var(--surface-tint)] p-0.5 text-[11px]">
                  <button
                    type="button"
                    onClick={() => setDarkMode(false)}
                    className={`px-2.5 py-1 rounded-md font-semibold flex items-center gap-1 transition-colors ${
                      !darkMode
                        ? 'bg-white text-slate-900 shadow-sm'
                        : 'text-slate-600 dark:text-slate-400'
                    }`}
                  >
                    <Sun className="w-3 h-3" /> Turno Día
                  </button>
                  <button
                    type="button"
                    onClick={() => setDarkMode(true)}
                    className={`px-2.5 py-1 rounded-md font-semibold flex items-center gap-1 transition-colors ${
                      darkMode
                        ? 'bg-slate-800 text-white shadow-sm'
                        : 'text-slate-600 dark:text-slate-400'
                    }`}
                  >
                    <Moon className="w-3 h-3" /> Turno Noche
                  </button>
                </div>
              </div>

              <div className="grid grid-cols-1 sm:grid-cols-2 gap-2.5">
                {THEME_PRESETS.map((preset) => {
                  const selected = appearance.themePresetId === preset.id;
                  return (
                    <button
                      key={preset.id}
                      type="button"
                      onClick={() =>
                        updateAppearance({
                          themePresetId: preset.id,
                          customBrandHex: preset.hex,
                        })
                      }
                      className={`p-3 rounded-xl border text-left transition-all flex items-start gap-3 ${
                        selected
                          ? 'border-brand-600 bg-brand-50/70 dark:bg-brand-900/30 ring-1 ring-brand-600/30'
                          : 'border-slate-200 dark:border-slate-700 hover:border-brand-300 bg-white dark:bg-slate-800/60'
                      }`}
                    >
                      {/* Swatch dual: primario + lienzo */}
                      <div className="shrink-0 flex flex-col gap-1">
                        <span
                          className="w-8 h-8 rounded-lg border border-black/10 flex items-center justify-center shadow-sm"
                          style={{ backgroundColor: preset.hex }}
                        >
                          {selected && <Check className="w-4 h-4 text-white" />}
                        </span>
                        <span
                          className="w-8 h-2 rounded border"
                          style={{
                            backgroundColor: preset.canvasBg,
                            borderColor: preset.surfaceBorder,
                          }}
                        />
                      </div>
                      <div className="min-w-0 flex-1">
                        <div className="flex items-center gap-1.5 flex-wrap">
                          <span className="text-xs font-bold text-slate-900 dark:text-white">
                            {preset.name}
                          </span>
                          {preset.badge && (
                            <span className="px-1.5 py-0.5 text-[10px] font-bold rounded bg-brand-600 text-white">
                              {preset.badge}
                            </span>
                          )}
                        </div>
                        <p className="text-[11px] text-slate-500 dark:text-slate-400 mt-0.5 leading-snug">
                          {preset.subtitle}
                        </p>
                      </div>
                    </button>
                  );
                })}

                {/* Selector de color libre */}
                <div
                  className={`p-3 rounded-xl border flex items-center gap-3 ${
                    appearance.themePresetId === 'custom'
                      ? 'border-brand-600 bg-brand-50/70 dark:bg-brand-900/30 ring-1 ring-brand-600/30'
                      : 'border-slate-200 dark:border-slate-700 bg-white dark:bg-slate-800/60'
                  }`}
                >
                  <label className="relative cursor-pointer shrink-0">
                    <input
                      type="color"
                      aria-label="Elegir color personalizado"
                      value={appearance.customBrandHex}
                      onChange={(e) =>
                        updateAppearance({
                          themePresetId: 'custom',
                          customBrandHex: e.target.value.toUpperCase(),
                        })
                      }
                      className="w-9 h-9 rounded-lg border border-slate-300 cursor-pointer p-0.5 bg-white"
                    />
                  </label>
                  <div className="min-w-0 flex-1">
                    <div className="text-xs font-bold text-slate-900 dark:text-white">
                      Color personalizado
                    </div>
                    <div className="flex items-center gap-1.5 mt-1">
                      <input
                        type="text"
                        value={appearance.customBrandHex}
                        onChange={(e) => {
                          const val = e.target.value;
                          if (/^#[0-9A-Fa-f]{0,6}$/.test(val)) {
                            updateAppearance({
                              themePresetId: 'custom',
                              customBrandHex: val.toUpperCase(),
                            });
                          }
                        }}
                        placeholder="#8C1022"
                        className="w-24 px-2 py-0.5 text-xs font-mono rounded border border-slate-300 dark:border-slate-600 bg-slate-50 dark:bg-slate-900 text-slate-800 dark:text-slate-100"
                      />
                      <span className="text-[10px] text-slate-500">HEX libre</span>
                    </div>
                  </div>
                </div>
              </div>

              {/* Densidad de tablas */}
              <div className="pt-2 border-t border-slate-100 dark:border-slate-800 flex flex-wrap items-center justify-between gap-2 text-xs">
                <div>
                  <span className="font-bold text-slate-800 dark:text-slate-200">
                    Densidad de tablas clínicas
                  </span>
                  <p className="text-[11px] text-slate-500">
                    Ajusta el espaciado vertical en POS, Kardex, Semáforo y SUNAT.
                  </p>
                </div>
                <div className="inline-flex rounded-lg border border-[var(--surface-border)] bg-[var(--surface-tint)] p-0.5 text-[11px]">
                  <button
                    type="button"
                    onClick={() => updateAppearance({ tableDensity: 'comfortable' })}
                    className={`px-3 py-1 rounded-md font-semibold ${
                      appearance.tableDensity === 'comfortable'
                        ? 'bg-brand-600 text-white'
                        : 'text-slate-600 dark:text-slate-300'
                    }`}
                  >
                    Estándar
                  </button>
                  <button
                    type="button"
                    onClick={() => updateAppearance({ tableDensity: 'compact' })}
                    className={`px-3 py-1 rounded-md font-semibold ${
                      appearance.tableDensity === 'compact'
                        ? 'bg-brand-600 text-white'
                        : 'text-slate-600 dark:text-slate-300'
                    }`}
                  >
                    Compacta
                  </button>
                </div>
              </div>
            </section>

            {/* 2. IMAGEN DE FONDO DEL ESCRITORIO */}
            <section className="rounded-xl border border-[var(--surface-border)] bg-white dark:bg-slate-900 p-4 space-y-3.5">
              <div className="flex flex-wrap items-center justify-between gap-2">
                <h3 className="text-xs font-extrabold uppercase tracking-wide text-slate-700 dark:text-slate-200 flex items-center gap-1.5">
                  <ImageIcon className="w-4 h-4 text-brand-600" />
                  2. Fondo del Escritorio MDI (Color, Patrón o Imagen)
                </h3>
                <div className="inline-flex rounded-lg border border-[var(--surface-border)] bg-[var(--surface-tint)] p-0.5 text-[11px]">
                  {(
                    [
                      { key: 'solid', label: 'Color sólido' },
                      { key: 'pattern', label: 'Patrón sutil' },
                      { key: 'image', label: 'Imagen' },
                    ] as Array<{ key: BackgroundType; label: string }>
                  ).map((opt) => (
                    <button
                      key={opt.key}
                      type="button"
                      onClick={() => updateAppearance({ backgroundType: opt.key })}
                      className={`px-2.5 py-1 rounded-md font-semibold transition-colors ${
                        appearance.backgroundType === opt.key
                          ? 'bg-brand-600 text-white shadow-sm'
                          : 'text-slate-600 dark:text-slate-300'
                      }`}
                    >
                      {opt.label}
                    </button>
                  ))}
                </div>
              </div>

              {appearance.backgroundType === 'pattern' && (
                <div className="grid grid-cols-3 gap-2.5">
                  {PATTERNS.map((pat) => {
                    const active = appearance.patternId === pat.id;
                    return (
                      <button
                        key={pat.id}
                        type="button"
                        onClick={() => updateAppearance({ patternId: pat.id })}
                        className={`p-2 rounded-xl border text-left transition-colors ${
                          active
                            ? 'border-brand-600 ring-1 ring-brand-600/30'
                            : 'border-slate-200 dark:border-slate-700 hover:border-brand-300'
                        }`}
                      >
                        <div
                          className={`h-14 rounded-lg border border-[var(--surface-border)] mb-1.5 ${pat.previewClass}`}
                          style={{ backgroundColor: 'var(--canvas-bg)' }}
                        />
                        <div className="text-xs font-bold text-slate-800 dark:text-slate-100">
                          {pat.name}
                        </div>
                        <div className="text-[10px] text-slate-500">{pat.desc}</div>
                      </button>
                    );
                  })}
                </div>
              )}

              {appearance.backgroundType === 'image' && (
                <div className="space-y-3">
                  <div className="grid grid-cols-1 sm:grid-cols-2 gap-2.5">
                    {/* Subida local */}
                    <div className="p-3 rounded-xl border border-dashed border-[var(--surface-border)] bg-[var(--surface-tint)]/60 flex flex-col justify-between gap-2">
                      <div>
                        <div className="text-xs font-bold text-slate-800 dark:text-slate-100 flex items-center gap-1.5">
                          <Upload className="w-3.5 h-3.5 text-brand-600" />
                          Subir imagen desde tu PC
                        </div>
                        <p className="text-[11px] text-slate-500 mt-0.5">
                          JPG, PNG o WebP. Se optimiza automáticamente para cargar al instante.
                        </p>
                      </div>
                      <input
                        ref={fileInputRef}
                        type="file"
                        accept="image/*"
                        onChange={handleUploadImage}
                        className="hidden"
                      />
                      <button
                        type="button"
                        disabled={uploading}
                        onClick={() => fileInputRef.current?.click()}
                        className="w-full py-2 px-3 rounded-lg bg-brand-600 hover:bg-brand-700 text-white text-xs font-bold flex items-center justify-center gap-1.5 transition-colors"
                      >
                        <Upload className="w-3.5 h-3.5" />
                        {uploading ? 'Optimizando imagen...' : 'Elegir archivo de imagen'}
                      </button>
                    </div>

                    {/* URL directa */}
                    <form
                      onSubmit={handleApplyUrl}
                      className="p-3 rounded-xl border border-[var(--surface-border)] bg-slate-50/70 dark:bg-slate-800/60 flex flex-col justify-between gap-2"
                    >
                      <div>
                        <div className="text-xs font-bold text-slate-800 dark:text-slate-100 flex items-center gap-1.5">
                          <Link2 className="w-3.5 h-3.5 text-brand-600" />
                          O usar una URL de imagen
                        </div>
                        <input
                          type="url"
                          value={urlDraft}
                          onChange={(e) => setUrlDraft(e.target.value)}
                          placeholder="https://ejemplo.com/fondo-farmacia.jpg"
                          className="mt-1.5 w-full px-2.5 py-1.5 text-xs rounded-lg border border-slate-300 dark:border-slate-600 bg-white dark:bg-slate-900 text-slate-900 dark:text-white"
                        />
                      </div>
                      <div className="flex items-center gap-1.5">
                        <button
                          type="submit"
                          className="flex-1 py-1.5 px-3 rounded-lg bg-slate-800 hover:bg-slate-900 dark:bg-brand-600 dark:hover:bg-brand-700 text-white text-xs font-bold"
                        >
                          Aplicar URL
                        </button>
                        {appearance.backgroundImageUrl && (
                          <button
                            type="button"
                            onClick={() => {
                              setUrlDraft('');
                              updateAppearance({ backgroundImageUrl: '', backgroundType: 'solid' });
                              notify('ok', 'Imagen de fondo removida.');
                            }}
                            title="Quitar imagen"
                            className="p-1.5 rounded-lg border border-red-200 bg-red-50 text-red-700 hover:bg-red-100"
                          >
                            <Trash2 className="w-3.5 h-3.5" />
                          </button>
                        )}
                      </div>
                    </form>
                  </div>

                  {/* Controles de legibilidad */}
                  <div className="grid grid-cols-1 sm:grid-cols-3 gap-3 p-3 rounded-xl bg-[var(--surface-tint)]/60 border border-[var(--surface-border)] text-xs">
                    <div>
                      <div className="flex justify-between font-semibold text-slate-700 dark:text-slate-200 mb-1">
                        <span className="flex items-center gap-1">
                          <Sliders className="w-3 h-3 text-brand-600" /> Velo protector
                        </span>
                        <span className="font-mono tabular-nums">
                          {appearance.backgroundOverlayOpacity}%
                        </span>
                      </div>
                      <input
                        type="range"
                        min={0}
                        max={92}
                        value={appearance.backgroundOverlayOpacity}
                        onChange={(e) =>
                          updateAppearance({ backgroundOverlayOpacity: Number(e.target.value) })
                        }
                        className="w-full accent-brand-600"
                      />
                    </div>

                    <div>
                      <div className="flex justify-between font-semibold text-slate-700 dark:text-slate-200 mb-1">
                        <span>Desenfoque (Blur)</span>
                        <span className="font-mono tabular-nums">{appearance.backgroundBlurPx} px</span>
                      </div>
                      <input
                        type="range"
                        min={0}
                        max={12}
                        value={appearance.backgroundBlurPx}
                        onChange={(e) =>
                          updateAppearance({ backgroundBlurPx: Number(e.target.value) })
                        }
                        className="w-full accent-brand-600"
                      />
                    </div>

                    <div>
                      <div className="flex justify-between font-semibold text-slate-700 dark:text-slate-200 mb-1">
                        <span>Solidez ventanas</span>
                        <span className="font-mono tabular-nums">{appearance.panelOpacity}%</span>
                      </div>
                      <input
                        type="range"
                        min={88}
                        max={100}
                        value={appearance.panelOpacity}
                        onChange={(e) =>
                          updateAppearance({ panelOpacity: Number(e.target.value) })
                        }
                        className="w-full accent-brand-600"
                      />
                    </div>
                  </div>
                </div>
              )}

              {appearance.backgroundType === 'solid' && (
                <p className="text-xs text-slate-500 dark:text-slate-400">
                  El escritorio utiliza el lienzo limpio tintado del tema seleccionado para máxima claridad durante jornadas de 8+ horas. Cambie a <b>Patrón sutil</b> o <b>Imagen</b> para personalizar el fondo.
                </p>
              )}
            </section>
          </div>

          {/* COLUMNA DERECHA: Vista Previa en Vivo + Perfil RBAC */}
          <div className="lg:col-span-5 space-y-4">
            {/* MINI-PREVIEW DEL ESCRITORIO MDI */}
            <section className="rounded-xl border border-[var(--surface-border)] bg-white dark:bg-slate-900 p-4 space-y-2.5">
              <div className="text-xs font-extrabold uppercase tracking-wide text-slate-700 dark:text-slate-200">
                Vista previa en vivo del escritorio MDI
              </div>

              <div
                className={`relative h-52 rounded-xl border border-[var(--surface-border)] overflow-hidden p-2.5 flex flex-col gap-2 ${activePatternClass}`}
                style={{ backgroundColor: 'var(--canvas-bg)' }}
              >
                {appearance.backgroundType === 'image' && appearance.backgroundImageUrl && (
                  <>
                    <div
                      className="absolute inset-0 bg-cover bg-center scale-105"
                      style={{
                        backgroundImage: `url("${appearance.backgroundImageUrl}")`,
                        filter: `blur(${appearance.backgroundBlurPx}px)`,
                      }}
                    />
                    <div
                      className="absolute inset-0"
                      style={{
                        backgroundColor: 'var(--canvas-bg)',
                        opacity: appearance.backgroundOverlayOpacity / 100,
                      }}
                    />
                  </>
                )}

                {/* Mini Topbar */}
                <div className="relative z-10 h-6 rounded-md bg-white/95 dark:bg-slate-900/95 border border-[var(--surface-border)] px-2 flex items-center justify-between text-[9px]">
                  <div className="flex items-center gap-1.5">
                    <span className="w-3.5 h-3.5 rounded bg-brand-600 text-white font-bold flex items-center justify-center text-[8px]">
                      SF
                    </span>
                    <span className="font-bold text-slate-800 dark:text-white">SOSFAR</span>
                    <span className="px-1.5 py-0.5 rounded bg-brand-50 text-brand-700 border border-brand-200 font-bold">
                      POS
                    </span>
                  </div>
                  <span className="px-1.5 py-0.5 rounded bg-emerald-50 text-emerald-700 border border-emerald-200 font-bold">
                    Caja abierta
                  </span>
                </div>

                {/* 2 Mini Ventanas MDI */}
                <div className="relative z-10 flex-1 grid grid-cols-12 gap-2 min-h-0">
                  <div
                    className="col-span-7 rounded-lg border border-[var(--surface-border)] overflow-hidden flex flex-col shadow-sm"
                    style={{ backgroundColor: 'var(--panel-bg)' }}
                  >
                    <div className="h-5 px-2 bg-[var(--surface-tint)] border-b border-[var(--surface-border)] flex items-center justify-between text-[9px] font-bold text-slate-700 dark:text-slate-200">
                      <span>Inventario & Lotes</span>
                      <span className="flex gap-0.5 text-[8px] text-slate-400">
                        <span>−</span>
                        <span>□</span>
                        <span>×</span>
                      </span>
                    </div>
                    <div className="p-2 space-y-1.5 text-[9px]">
                      <div className="flex justify-between items-center">
                        <span className="font-mono text-slate-500">AMX-500</span>
                        <span className="px-1.5 py-0.5 rounded bg-emerald-50 text-emerald-700 border border-emerald-200 font-bold">
                          Vigente
                        </span>
                      </div>
                      <div className="flex justify-between items-center">
                        <span className="font-mono text-slate-500">PAR-500</span>
                        <span className="px-1.5 py-0.5 rounded bg-amber-50 text-amber-800 border border-amber-200 font-bold">
                          Próx. 30d
                        </span>
                      </div>
                      <div className="flex justify-between items-center">
                        <span className="font-mono text-slate-500">OMP-020</span>
                        <span className="px-1.5 py-0.5 rounded bg-red-50 text-red-700 border border-red-200 font-bold">
                          Stock bajo
                        </span>
                      </div>
                    </div>
                  </div>

                  <div
                    className="col-span-5 rounded-lg border border-[var(--surface-border)] overflow-hidden flex flex-col justify-between shadow-sm"
                    style={{ backgroundColor: 'var(--panel-bg)' }}
                  >
                    <div className="h-5 px-2 bg-[var(--surface-tint)] border-b border-[var(--surface-border)] flex items-center justify-between text-[9px] font-bold text-slate-700 dark:text-slate-200">
                      <span>Caja rápida</span>
                      <span className="text-[8px] text-slate-400">×</span>
                    </div>
                    <div className="p-2 space-y-1.5">
                      <div className="flex justify-between text-[9px] text-slate-600 dark:text-slate-300">
                        <span>Total a cobrar</span>
                        <span className="font-extrabold font-mono text-brand-600">S/ 241.00</span>
                      </div>
                      <div className="py-1 rounded bg-brand-600 text-white text-center text-[9px] font-bold">
                        Cobrar S/ 241.00
                      </div>
                    </div>
                  </div>
                </div>
              </div>
            </section>

            {/* PERFIL Y PERMISOS */}
            <section className="rounded-xl border border-[var(--surface-border)] bg-white dark:bg-slate-900 p-4 space-y-3">
              <h3 className="text-xs font-extrabold uppercase tracking-wide text-slate-700 dark:text-slate-200 flex items-center gap-1.5">
                <ShieldCheck className="w-4 h-4 text-brand-600" />
                Mi Sesión y Permisos RBAC
              </h3>
              {currentUser && (
                <div className="space-y-2 text-xs">
                  <div className="flex items-center justify-between p-2.5 rounded-lg bg-[var(--surface-tint)] border border-[var(--surface-border)]">
                    <div>
                      <div className="font-bold text-slate-900 dark:text-white">
                        {currentUser.fullName}
                      </div>
                      <div className="text-[11px] font-mono text-slate-500">
                        @{currentUser.username} · Sede #{currentUser.branchId}
                      </div>
                    </div>
                    <div className="flex gap-1">
                      {currentUser.roles.map((r) => (
                        <span
                          key={r}
                          className="px-2 py-0.5 rounded-md bg-brand-600 text-white text-[10px] font-bold font-mono"
                        >
                          {r}
                        </span>
                      ))}
                    </div>
                  </div>
                  <div className="flex flex-wrap gap-1">
                    {currentUser.permissions.map((p) => (
                      <span
                        key={p}
                        className="px-1.5 py-0.5 rounded border border-slate-200 dark:border-slate-700 bg-slate-50 dark:bg-slate-800 font-mono text-[10px] text-slate-600 dark:text-slate-300"
                      >
                        {p}
                      </span>
                    ))}
                  </div>
                </div>
              )}

              <div className="pt-2 border-t border-slate-100 dark:border-slate-800 space-y-1.5 text-[11px] text-slate-600 dark:text-slate-400">
                <div className="font-bold text-slate-800 dark:text-slate-200 flex items-center gap-1.5">
                  <Keyboard className="w-3.5 h-3.5 text-brand-600" /> Atajos de teclado POS & MDI
                </div>
                <div className="grid grid-cols-2 gap-1 font-mono text-[10px]">
                  <span>F2 · Buscar producto</span>
                  <span>F12 · Cobrar venta</span>
                  <span>F6 · Historial cliente</span>
                  <span>F8 · Guardar preventa</span>
                  <span>Alt+1..9 · Abrir módulos</span>
                  <span>Alt+S · Pantalla dividida</span>
                </div>
              </div>
            </section>
          </div>
        </div>
        )}
      </div>
    </div>
  );
}
