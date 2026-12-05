import { lazy } from 'react';
import {
  ArrowLeftRight,
  Boxes,
  FileCheck2,
  FileSpreadsheet,
  FileText,
  Package,
  Settings,
  ShoppingCart,
  Truck,
  Users,
} from 'lucide-react';
import PosModule from '../../features/pos/PosModule';
import { MdiModuleDefinition } from './types';

const CatalogModule = lazy(() => import('../../features/catalog/CatalogModule'));
const ProductDetailModule = lazy(() => import('../../features/catalog/ProductDetailModule'));
const CustomersModule = lazy(() => import('../../features/customers/CustomersModule'));
const InventoryModule = lazy(() => import('../../features/inventory/InventoryModule'));
const PurchasesModule = lazy(() => import('../../features/purchases/PurchasesModule'));
const ReportsModule = lazy(() => import('../../features/reports/ReportsModule'));
const SettingsModule = lazy(() => import('../../features/settings/SettingsModule'));
const SunatModule = lazy(() => import('../../features/sunat/SunatModule'));
const TransfersModule = lazy(() => import('../../features/transfers/TransfersModule'));

/**
 * Registro extensible de modulos MDI.
 * Para agregar un nuevo modulo al sistema, basta con registrarlo aqui o llamar a registerModule().
 */
export const MODULE_REGISTRY: Record<string, MdiModuleDefinition> = {
  pos: {
    id: 'pos',
    title: 'POS & Caja',
    shortTitle: 'POS',
    description: 'Mostrador de alta velocidad, preventas, FEFO en vivo y emisión de comprobantes.',
    category: 'Ventas',
    icon: ShoppingCart,
    allowMultiple: true,
    shortcut: 'Alt+1',
    requiredAnyPermissions: ['POS_SELL', 'POS_ORDER'],
    component: PosModule,
  },
  inventory: {
    id: 'inventory',
    title: 'Almacén & Lotes',
    shortTitle: 'Almacén',
    description: 'Apertura (37) y reajustes de ingreso/salida (08/09) por lote y vencimiento.',
    category: 'Almacén',
    icon: Boxes,
    allowMultiple: true,
    shortcut: 'Alt+2',
    requiredAnyPermissions: ['INVENTORY_READ'],
    component: InventoryModule,
  },
  purchases: {
    id: 'purchases',
    title: 'Compras (COSP)',
    shortTitle: 'Compras',
    description: 'Ingreso de facturas/guías, bonificaciones y recálculo de Costo Promedio Ponderado.',
    category: 'Almacén',
    icon: Truck,
    allowMultiple: true,
    shortcut: 'Alt+3',
    requiredAnyPermissions: ['PURCHASES_MANAGE'],
    component: PurchasesModule,
  },
  catalog: {
    id: 'catalog',
    title: 'Catálogo',
    shortTitle: 'Catálogo',
    description: 'Maestro farmacéutico 3FN, presentaciones múltiples y apertura de fichas.',
    category: 'Catálogo',
    icon: Package,
    allowMultiple: false,
    shortcut: 'Alt+4',
    requiredAnyPermissions: ['CATALOG_READ'],
    component: CatalogModule,
  },
  reports: {
    id: 'reports',
    title: 'Kardex & Semáforo',
    shortTitle: 'Reportes',
    description: 'Semáforo de vencimientos, Kardex FEFO/FIFO, Psicotrópicos, Conteo Ciego e Invariantes.',
    category: 'Reportes',
    icon: FileSpreadsheet,
    allowMultiple: true,
    shortcut: 'Alt+5',
    requiredAnyPermissions: ['REPORTS_VIEW'],
    component: ReportsModule,
  },
  customers: {
    id: 'customers',
    title: 'Clientes & Turno',
    shortTitle: 'Clientes',
    description: 'Padrón DNI/RUC, líneas de crédito, arqueo de caja y cambio de operador.',
    category: 'Administración',
    icon: Users,
    allowMultiple: false,
    shortcut: 'Alt+6',
    requiredAnyPermissions: ['CATALOG_READ'],
    component: CustomersModule,
  },
  transfers: {
    id: 'transfers',
    title: 'Transferencias',
    shortTitle: 'Traslados',
    description: 'Traslado de lotes entre almacenes conservando lote y fecha de vencimiento.',
    category: 'Almacén',
    icon: ArrowLeftRight,
    allowMultiple: true,
    shortcut: 'Alt+7',
    requiredAnyPermissions: ['INVENTORY_TRANSFER', 'INVENTORY_READ'],
    component: TransfersModule,
  },
  sunat: {
    id: 'sunat',
    title: 'Facturación SUNAT',
    shortTitle: 'SUNAT',
    description: 'Bandeja asíncrona OSE/SUNAT, XML UBL 2.1, Resumen Diario, CDR y reintentos.',
    category: 'Ventas',
    icon: FileCheck2,
    allowMultiple: false,
    shortcut: 'Alt+8',
    requiredAnyPermissions: ['SUNAT_MANAGE'],
    component: SunatModule,
  },
  settings: {
    id: 'settings',
    title: 'Configuración',
    shortTitle: 'Ajustes',
    description: 'Personalización de color de marca, imagen de fondo del escritorio MDI y preferencias.',
    category: 'Administración',
    icon: Settings,
    allowMultiple: false,
    shortcut: 'Alt+9',
    component: SettingsModule,
  },
  'product-detail': {
    id: 'product-detail',
    title: 'Ficha de Producto',
    shortTitle: 'Ficha',
    description: 'Detalle individual de medicamento, lotes FEFO y presentaciones.',
    category: 'Catálogo',
    icon: FileText,
    allowMultiple: true,
    hiddenFromLauncher: true,
    component: ProductDetailModule,
  },
};

export function registerModule(definition: MdiModuleDefinition): void {
  MODULE_REGISTRY[definition.id] = definition;
}

export function getModule(moduleId: string): MdiModuleDefinition | undefined {
  return MODULE_REGISTRY[moduleId];
}

export function getLauncherModules(): MdiModuleDefinition[] {
  return Object.values(MODULE_REGISTRY).filter((m) => !m.hiddenFromLauncher);
}
