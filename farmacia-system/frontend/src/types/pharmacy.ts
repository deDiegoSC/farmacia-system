export interface Presentation {
  id: number;
  unitId: number;
  unitCode: string;
  unitName: string;
  factorBase: number;
  priceInclIgv: number;
  isDefaultSale: boolean;
  barcode: string;
}

export interface LotSummary {
  lotId: number;
  lotCode: string;
  expirationDate: string;
  stockBase: number;
  daysToExpire: number;
  semaphore: 'VENCIDO' | 'ROJO_30' | 'AMARILLO_90' | 'VERDE';
}

export interface Product {
  id: number;
  sku: string;
  name: string;
  laboratoryId?: number;
  laboratoryName: string;
  therapeuticActionId?: number;
  therapeuticActionName: string;
  baseUnitCode: string;
  allowFraction: boolean;
  taxTypeCode: string;
  taxRate: number;
  maxDiscountPct: number;
  incentivePerPack: number;
  minStock: number;
  shelfLocation: string;
  sanitaryRegistration: string;
  digemidCode?: string;
  isPsychotropic: boolean;
  requiresPrescription: boolean;
  stockBase: number;
  avgCost: number;
  activeIngredientsSummary: string;
  presentations: Presentation[];
  activeLots: LotSummary[];
}

export interface CartItem {
  product: Product;
  presentation: Presentation;
  quantityDisplay: number;
  discountAmount: number;
  fefoSummary: string;
  doctorId?: number;
  prescriptionCode?: string;
  patientName?: string;
  patientDocNumber?: string;
}

export interface PaymentLine {
  paymentMethod: 'CASH' | 'YAPE' | 'PLIN' | 'CARD_POS' | 'TRANSFER' | 'CREDIT';
  amount: number;
  referenceCode?: string;
}

export interface MastersData {
  warehouses: any[];
  laboratories: any[];
  activeIngredients: any[];
  therapeuticActions: any[];
  pharmaceuticalForms: any[];
  units: any[];
  taxTypes?: any[];
  suppliers: any[];
  doctors: any[];
}
