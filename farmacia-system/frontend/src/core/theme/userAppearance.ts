export type ThemePresetId =
  | 'burgundy'
  | 'ocean'
  | 'emerald'
  | 'indigo'
  | 'graphite'
  | 'custom';

export type BackgroundType = 'solid' | 'pattern' | 'image';
export type PatternId = 'clinical-dots' | 'soft-grid' | 'warm-gradient';
export type TableDensity = 'comfortable' | 'compact';

export interface UserAppearance {
  darkMode: boolean;
  themePresetId: ThemePresetId;
  customBrandHex: string;
  backgroundType: BackgroundType;
  patternId: PatternId;
  backgroundImageUrl: string;
  backgroundOverlayOpacity: number; // 0 - 92
  backgroundBlurPx: number; // 0 - 12
  panelOpacity: number; // 88 - 100
  tableDensity: TableDensity;
}

export interface ThemePresetDefinition {
  id: Exclude<ThemePresetId, 'custom'>;
  name: string;
  subtitle: string;
  badge?: string;
  hex: string;
  canvasBg: string;
  surfaceTint: string;
  surfaceBorder: string;
}

export const THEME_PRESETS: ThemePresetDefinition[] = [
  {
    id: 'burgundy',
    name: 'Burdeos Farmacia',
    subtitle: 'Vino clínico sobrio sobre lienzo crema rosado',
    hex: '#8C1022',
    canvasBg: '#FDF6F6',
    surfaceTint: '#FBF1F2',
    surfaceBorder: '#E8D2D5',
  },
  {
    id: 'ocean',
    name: 'Azul Petróleo',
    subtitle: 'Clínico tradicional de alta claridad',
    hex: '#0369A1',
    canvasBg: '#F4F8FB',
    surfaceTint: '#EEF5FA',
    surfaceBorder: '#D2E3EE',
  },
  {
    id: 'emerald',
    name: 'Verde Botica',
    subtitle: 'Teal sanitario equilibrado para turnos largos',
    badge: 'Recomendado clínico',
    hex: '#0F766E',
    canvasBg: '#F3FAF8',
    surfaceTint: '#EBF6F3',
    surfaceBorder: '#CBE5DF',
  },
  {
    id: 'indigo',
    name: 'Índigo Hospitalario',
    subtitle: 'Corporativo elegante de bajo brillo',
    hex: '#3730A3',
    canvasBg: '#F5F6FC',
    surfaceTint: '#EEF0FA',
    surfaceBorder: '#D7DCF2',
  },
  {
    id: 'graphite',
    name: 'Grafito Sobrio',
    subtitle: 'Neutro minimalista sin distracciones',
    hex: '#334155',
    canvasBg: '#F8FAFC',
    surfaceTint: '#F1F5F9',
    surfaceBorder: '#DCE3EC',
  },
];

export const DEFAULT_APPEARANCE: UserAppearance = {
  darkMode: false,
  themePresetId: 'emerald',
  customBrandHex: '#0F766E',
  backgroundType: 'solid',
  patternId: 'clinical-dots',
  backgroundImageUrl: '',
  backgroundOverlayOpacity: 68,
  backgroundBlurPx: 2,
  panelOpacity: 97,
  tableDensity: 'comfortable',
};

function clamp(n: number, min: number, max: number): number {
  return Math.max(min, Math.min(max, n));
}

function hexToRgb(hex: string): [number, number, number] {
  const clean = hex.replace('#', '').trim();
  const normalized =
    clean.length === 3
      ? clean
          .split('')
          .map((c) => c + c)
          .join('')
      : clean.padEnd(6, '0').slice(0, 6);
  const num = Number.parseInt(normalized, 16);
  if (Number.isNaN(num)) return [140, 16, 34];
  return [(num >> 16) & 255, (num >> 8) & 255, num & 255];
}

function mixRgb(
  base: [number, number, number],
  target: [number, number, number],
  weight: number,
): [number, number, number] {
  return [
    Math.round(base[0] * (1 - weight) + target[0] * weight),
    Math.round(base[1] * (1 - weight) + target[1] * weight),
    Math.round(base[2] * (1 - weight) + target[2] * weight),
  ];
}

function toRgbTriplet(rgb: [number, number, number]): string {
  return `${rgb[0]} ${rgb[1]} ${rgb[2]}`;
}

function toHex(rgb: [number, number, number]): string {
  return `#${rgb.map((v) => clamp(v, 0, 255).toString(16).padStart(2, '0')).join('')}`;
}

export function buildPaletteFromHex(hex: string) {
  const base = hexToRgb(hex);
  const white: [number, number, number] = [255, 255, 255];
  const black: [number, number, number] = [15, 23, 42];

  return {
    50: toRgbTriplet(mixRgb(base, white, 0.94)),
    100: toRgbTriplet(mixRgb(base, white, 0.86)),
    200: toRgbTriplet(mixRgb(base, white, 0.72)),
    300: toRgbTriplet(mixRgb(base, white, 0.52)),
    400: toRgbTriplet(mixRgb(base, white, 0.28)),
    500: toRgbTriplet(mixRgb(base, white, 0.1)),
    600: toRgbTriplet(base),
    700: toRgbTriplet(mixRgb(base, black, 0.16)),
    800: toRgbTriplet(mixRgb(base, black, 0.32)),
    900: toRgbTriplet(mixRgb(base, black, 0.48)),
    canvasBg: toHex(mixRgb(base, white, 0.96)),
    surfaceTint: toHex(mixRgb(base, white, 0.93)),
    surfaceBorder: toHex(mixRgb(base, white, 0.8)),
  };
}

export function applyAppearanceToDocument(
  appearance: UserAppearance,
  darkMode: boolean,
): void {
  if (typeof document === 'undefined') return;
  const root = document.documentElement;

  const preset =
    appearance.themePresetId !== 'custom'
      ? THEME_PRESETS.find((p) => p.id === appearance.themePresetId)
      : undefined;

  const activeHex = preset ? preset.hex : appearance.customBrandHex || '#8C1022';
  const palette = buildPaletteFromHex(activeHex);

  root.style.setProperty('--brand-50', palette[50]);
  root.style.setProperty('--brand-100', palette[100]);
  root.style.setProperty('--brand-200', palette[200]);
  root.style.setProperty('--brand-300', palette[300]);
  root.style.setProperty('--brand-400', palette[400]);
  root.style.setProperty('--brand-500', palette[500]);
  root.style.setProperty('--brand-600', palette[600]);
  root.style.setProperty('--brand-700', palette[700]);
  root.style.setProperty('--brand-800', palette[800]);
  root.style.setProperty('--brand-900', palette[900]);

  const panelAlpha = clamp(appearance.panelOpacity, 88, 100) / 100;

  if (darkMode) {
    root.style.setProperty('--canvas-bg', '#0f1419');
    root.style.setProperty('--surface-tint', '#171f28');
    root.style.setProperty('--surface-border', '#2a3441');
    root.style.setProperty('--panel-bg', `rgba(18, 24, 32, ${panelAlpha})`);
  } else {
    root.style.setProperty('--canvas-bg', preset ? preset.canvasBg : palette.canvasBg);
    root.style.setProperty('--surface-tint', preset ? preset.surfaceTint : palette.surfaceTint);
    root.style.setProperty('--surface-border', preset ? preset.surfaceBorder : palette.surfaceBorder);
    root.style.setProperty('--panel-bg', `rgba(255, 255, 255, ${panelAlpha})`);
  }

  root.dataset.density = appearance.tableDensity || 'comfortable';
}

function storageKeyForUser(username: string): string {
  return `sosfar_appearance_v2_${(username || 'anon').toLowerCase()}`;
}

export function loadUserAppearance(username: string): UserAppearance {
  if (!username) return { ...DEFAULT_APPEARANCE };
  try {
    const raw = localStorage.getItem(storageKeyForUser(username));
    if (!raw) return { ...DEFAULT_APPEARANCE };
    const parsed = JSON.parse(raw);
    return { ...DEFAULT_APPEARANCE, ...parsed };
  } catch {
    return { ...DEFAULT_APPEARANCE };
  }
}

export function saveUserAppearance(username: string, appearance: UserAppearance): boolean {
  if (!username) return false;
  try {
    localStorage.setItem(storageKeyForUser(username), JSON.stringify(appearance));
    return true;
  } catch {
    return false;
  }
}

/**
 * Optimiza cualquier imagen subida a Data URL JPEG (<= 1440px) para guardar
 * de forma rápida y segura en localStorage por usuario.
 */
export function compressImageFileToDataUrl(file: File): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onerror = () => reject(new Error('No se pudo leer el archivo de imagen.'));
    reader.onload = () => {
      const img = new Image();
      img.onerror = () => reject(new Error('El archivo seleccionado no es una imagen válida.'));
      img.onload = () => {
        const maxDim = 1440;
        let { width, height } = img;
        if (width > maxDim || height > maxDim) {
          const ratio = Math.min(maxDim / width, maxDim / height);
          width = Math.round(width * ratio);
          height = Math.round(height * ratio);
        }
        const canvas = document.createElement('canvas');
        canvas.width = width;
        canvas.height = height;
        const ctx = canvas.getContext('2d');
        if (!ctx) {
          reject(new Error('No se pudo procesar la imagen en el navegador.'));
          return;
        }
        ctx.drawImage(img, 0, 0, width, height);
        resolve(canvas.toDataURL('image/jpeg', 0.82));
      };
      img.src = String(reader.result);
    };
    reader.readAsDataURL(file);
  });
}
