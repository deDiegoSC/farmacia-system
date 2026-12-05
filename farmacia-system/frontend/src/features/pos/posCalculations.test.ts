import { describe, expect, it } from 'vitest';
import { CartItem, Presentation, Product } from '../../types/pharmacy';
import {
  computeCartTotal,
  computeLineSubtotal,
  hasExcessDiscountInCart,
  isLineDiscountExcessive,
  needsFacturaRucWarning,
  validateMixedPaymentsTotal,
} from './posCalculations';

const mockProd = (maxDiscountPct: number): Product => ({
  id: 1,
  sku: 'PROD-0001',
  name: 'Paracetamol 500mg',
  laboratoryName: 'Lab',
  therapeuticActionName: 'Analgésico',
  baseUnitCode: 'UND',
  allowFraction: true,
  taxTypeCode: 'GRAVADO',
  taxRate: 18,
  maxDiscountPct,
  incentivePerPack: 0,
  minStock: 10,
  shelfLocation: 'A-1',
  sanitaryRegistration: 'EN-1',
  isPsychotropic: false,
  requiresPrescription: false,
  stockBase: 100,
  avgCost: 0.15,
  activeIngredientsSummary: 'Paracetamol',
  presentations: [],
  activeLots: [],
});

const mockPres = (priceInclIgv: number): Presentation => ({
  id: 1,
  unitId: 1,
  unitCode: 'CAJA',
  unitName: 'Caja',
  factorBase: 10,
  priceInclIgv,
  isDefaultSale: true,
  barcode: '77500001',
});

describe('posCalculations', () => {
  it('computes line subtotals and total cart accurately', () => {
    const cart: CartItem[] = [
      { product: mockProd(10), presentation: mockPres(20.0), quantityDisplay: 2, discountAmount: 2.0, fefoSummary: '' },
      { product: mockProd(5), presentation: mockPres(10.5), quantityDisplay: 1, discountAmount: 0, fefoSummary: '' },
    ];
    expect(computeLineSubtotal(cart[0])).toBe(38.0);
    expect(computeCartTotal(cart)).toBe(48.5);
  });

  it('detects excessive discount over maxDiscountPct', () => {
    const itemAllowed: CartItem = {
      product: mockProd(10),
      presentation: mockPres(100),
      quantityDisplay: 1,
      discountAmount: 10,
      fefoSummary: '',
    };
    const itemExcessive: CartItem = {
      product: mockProd(10),
      presentation: mockPres(100),
      quantityDisplay: 1,
      discountAmount: 15,
      fefoSummary: '',
    };
    expect(isLineDiscountExcessive(itemAllowed)).toBe(false);
    expect(isLineDiscountExcessive(itemExcessive)).toBe(true);
    expect(hasExcessDiscountInCart([itemAllowed, itemExcessive])).toBe(true);
  });

  it('flags FACTURA without 11-digit RUC and validates mixed payments', () => {
    expect(needsFacturaRucWarning('BOLETA', { doc_type: '1', doc_number: '12345678' })).toBe(false);
    expect(needsFacturaRucWarning('FACTURA', { doc_type: '1', doc_number: '12345678' })).toBe(true);
    expect(needsFacturaRucWarning('FACTURA', { doc_type: '6', doc_number: '20555111222' })).toBe(false);

    expect(validateMixedPaymentsTotal([{ amount: '20.10' }, { amount: '10.40' }], 30.5)).toEqual({
      valid: true,
      sum: 30.5,
    });
    expect(validateMixedPaymentsTotal([{ amount: '20.00' }, { amount: '10.00' }], 30.5).valid).toBe(false);
  });
});
