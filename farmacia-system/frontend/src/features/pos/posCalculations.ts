import { CartItem } from '../../types/pharmacy';

export function roundMoney(value: number): number {
  return Math.round((value + Number.EPSILON) * 100) / 100;
}

export function computeLineSubtotal(item: Pick<CartItem, 'presentation' | 'quantityDisplay' | 'discountAmount'>): number {
  const gross = item.presentation.priceInclIgv * item.quantityDisplay;
  return roundMoney(Math.max(0, gross - (item.discountAmount || 0)));
}

export function computeCartTotal(cart: CartItem[]): number {
  return roundMoney(cart.reduce((acc, item) => acc + computeLineSubtotal(item), 0));
}

export function isLineDiscountExcessive(item: Pick<CartItem, 'product' | 'presentation' | 'quantityDisplay' | 'discountAmount'>): boolean {
  const gross = item.presentation.priceInclIgv * item.quantityDisplay;
  if (gross <= 0 || !item.discountAmount || item.discountAmount <= 0) {
    return false;
  }
  const pct = (item.discountAmount / gross) * 100;
  return pct > Number(item.product.maxDiscountPct ?? 0) + 0.001;
}

export function hasExcessDiscountInCart(cart: CartItem[]): boolean {
  return cart.some((item) => isLineDiscountExcessive(item));
}

export function needsFacturaRucWarning(
  docType: 'BOLETA' | 'FACTURA' | 'NOTA_VENTA',
  customer?: { doc_type?: string; doc_number?: string } | null,
): boolean {
  if (docType !== 'FACTURA') return false;
  if (!customer) return true;
  return customer.doc_type !== '6' && !/^\d{11}$/.test(String(customer.doc_number || '').trim());
}

export function validateMixedPaymentsTotal(
  lines: Array<{ amount: string | number }>,
  expectedTotal: number,
): { valid: boolean; sum: number } {
  const sum = roundMoney(
    lines.reduce((acc, l) => {
      const n = Number(l.amount || 0);
      return acc + (n > 0 ? roundMoney(n) : 0);
    }, 0),
  );
  return {
    valid: Math.abs(sum - roundMoney(expectedTotal)) <= 0.005,
    sum,
  };
}
