import React, { useCallback, useEffect, useRef, useState } from 'react';
import {
  AlertTriangle,
  ArrowRightLeft,
  ClipboardList,
  History,
  Minus,
  Plus,
  Printer,
  Receipt,
  RotateCcw,
  Search,
  ShieldAlert,
  ShoppingCart,
  Sparkles,
  Trash2,
} from 'lucide-react';
import ThermalTicket80mmModal from '../../components/receipt/ThermalTicket80mmModal';
import {
  ErrorState,
  formatDatePE,
  formatPEN,
  PsychotropicBadge,
  SemaphoreBadge,
  SkeletonRows,
} from '../../components/ui/DesignSystem';
import { useAppShared } from '../../core/context/AppSharedContext';
import { MdiModuleProps } from '../../core/mdi/types';
import { useMdiWindow } from '../../core/mdi/WindowManagerContext';
import { loadCatalogSnapshot, saveCatalogSnapshot } from '../../core/offline/offlineQueue';
import { generateIdempotencyKey, parseJsonSafe } from '../../core/utils/uuid';
import { CartItem, Presentation, Product } from '../../types/pharmacy';
import PosCreditNoteModal from './components/PosCreditNoteModal';
import PosCustomerHistoryModal from './components/PosCustomerHistoryModal';
import PosDiscountPinModal from './components/PosDiscountPinModal';
import PosPsychotropicModal from './components/PosPsychotropicModal';
import {
  computeCartTotal,
  hasExcessDiscountInCart,
  needsFacturaRucWarning,
} from './posCalculations';

type LeftViewMode = 'CATALOG' | 'ORDERS' | 'RECEIPTS';

export default function PosModule({ windowId, isActive }: MdiModuleProps) {
  const {
    warehouseId,
    masters,
    customers,
    activeCashSession,
    hasOpenCashSession,
    currentUser,
    hasPermission,
    dataVersion,
    broadcastDataChange,
    notify,
    queueOfflineOp,
  } = useAppShared();
  const { setDirty, setMeta, openModule } = useMdiWindow(windowId);

  const canSell = hasPermission('POS_SELL');
  const canVoidSale = hasPermission('POS_VOID_SALE');

  const [leftView, setLeftView] = useState<LeftViewMode>('CATALOG');
  const [loadingProducts, setLoadingProducts] = useState<boolean>(false);
  const [errorProducts, setErrorProducts] = useState<string | null>(null);

  const [searchQuery, setSearchQuery] = useState('');
  const [products, setProducts] = useState<Product[]>([]);
  const [highlightedRow, setHighlightedRow] = useState<number>(0);
  const [substitutes, setSubstitutes] = useState<Product[]>([]);
  const [selectedProdForSubs, setSelectedProdForSubs] = useState<Product | null>(null);
  const [cart, setCart] = useState<CartItem[]>([]);
  const [docType, setDocType] = useState<'BOLETA' | 'FACTURA' | 'NOTA_VENTA'>('BOLETA');
  const [selectedCustomerId, setSelectedCustomerId] = useState<number>(1);
  const [paymentMethod, setPaymentMethod] = useState<'CASH' | 'YAPE' | 'PLIN' | 'CARD_POS' | 'TRANSFER' | 'CREDIT'>('CASH');
  const [paymentReference, setPaymentReference] = useState<string>('');
  const [cashTendered, setCashTendered] = useState<string>('');
  const [mixedPaymentMode, setMixedPaymentMode] = useState<boolean>(false);
  const [mixedPayments, setMixedPayments] = useState<
    Array<{ id: string; paymentMethod: 'CASH' | 'YAPE' | 'PLIN' | 'CARD_POS' | 'TRANSFER' | 'CREDIT'; amount: string; referenceCode?: string }>
  >([
    { id: 'mp-cash', paymentMethod: 'CASH', amount: '', referenceCode: '' },
    { id: 'mp-yape', paymentMethod: 'YAPE', amount: '', referenceCode: '' },
  ]);
  const [discountPinModalOpen, setDiscountPinModalOpen] = useState<boolean>(false);
  const [discountSupervisorUsername, setDiscountSupervisorUsername] = useState<string>('');
  const [discountSupervisorPin, setDiscountSupervisorPin] = useState<string>('');
  const [customerSearchQuery, setCustomerSearchQuery] = useState<string>('');
  const [searchedCustomers, setSearchedCustomers] = useState<any[]>([]);
  const [pinnedCustomer, setPinnedCustomer] = useState<any | null>(null);
  const [catalogFilter, setCatalogFilter] = useState<'ALL' | 'EXPIRING_30' | 'LOW_STOCK' | 'PSYCHOTROPIC'>('ALL');

  const [pendingOrders, setPendingOrders] = useState<any[]>([]);
  const [ticketLookup, setTicketLookup] = useState<string>('');
  const [activeOrderId, setActiveOrderId] = useState<number | null>(null);
  const [recentSales, setRecentSales] = useState<any[]>([]);
  const [submittingCheckout, setSubmittingCheckout] = useState<boolean>(false);
  const [checkoutIdempotencyKey, setCheckoutIdempotencyKey] = useState<string>(() =>
    generateIdempotencyKey(),
  );
  const prevWarehouseIdRef = useRef<number>(warehouseId);
  const searchInputRef = useRef<HTMLInputElement>(null);
  const searchSeqRef = useRef<number>(0);
  const resultsQueryRef = useRef<string>('');
  const pendingEnterRef = useRef<boolean>(false);
  const rowRefs = useRef<Array<HTMLTableRowElement | null>>([]);
  const [qtyDrafts, setQtyDrafts] = useState<Record<string, string>>({});
  const [clearedUndo, setClearedUndo] = useState<{
    cart: CartItem[];
    activeOrderId: number | null;
  } | null>(null);
  const undoTimerRef = useRef<number | null>(null);

  // Modal Obligatorio de Psicotropicos (DIGEMID)
  const [psychoModalOpen, setPsychoModalOpen] = useState<boolean>(false);
  const [psychoPendingItem, setPsychoPendingItem] = useState<{
    product: Product;
    presentation: Presentation;
    cartIndex?: number;
  } | null>(null);
  const [psychoDoctorId, setPsychoDoctorId] = useState<number>(1);
  const [psychoPrescriptionCode, setPsychoPrescriptionCode] = useState<string>('');
  const [psychoPatientName, setPsychoPatientName] = useState<string>('');
  const [psychoPatientDoc, setPsychoPatientDoc] = useState<string>('');

  // Modal F6: Historial de Compras del Cliente
  const [historyModalOpen, setHistoryModalOpen] = useState<boolean>(false);
  const [customerHistory, setCustomerHistory] = useState<any[]>([]);

  // Modal Confirmacion Destructiva (Nota de Credito con Motivo y PIN Supervisor)
  const [ncModalSale, setNcModalSale] = useState<any | null>(null);
  const [ncReasonCode, setNcReasonCode] = useState<string>('01');
  const [ncReasonText, setNcReasonText] = useState<string>('Anulación de la operación');
  const [ncSupervisorUsername, setNcSupervisorUsername] = useState<string>('');
  const [ncSupervisorPin, setNcSupervisorPin] = useState<string>('');

  // Modal Ticket Térmico 80 mm
  const [ticketSaleId, setTicketSaleId] = useState<number | null>(null);
  const [autoPrintTicket, setAutoPrintTicket] = useState<boolean>(true);

  useEffect(() => {
    if (masters.doctors?.length > 0 && !psychoDoctorId) {
      setPsychoDoctorId(masters.doctors[0].id);
    }
  }, [masters.doctors, psychoDoctorId]);

  useEffect(() => {
    const clean = customerSearchQuery.trim();
    if (!clean) {
      setSearchedCustomers([]);
      return;
    }
    const timer = window.setTimeout(async () => {
      try {
        const res = await fetch(`/api/customers?q=${encodeURIComponent(clean)}&size=30`);
        if (res.ok) {
          const list = await res.json();
          if (Array.isArray(list)) {
            setSearchedCustomers(list);
          }
        }
      } catch {
        // Mantiene lista actual ante error transitorio
      }
    }, 220);
    return () => window.clearTimeout(timer);
  }, [customerSearchQuery, dataVersion]);

  const focusSearchInput = useCallback(() => {
    setTimeout(() => {
      searchInputRef.current?.focus();
      searchInputRef.current?.select();
    }, 30);
  }, []);

  const loadProducts = useCallback(
    async (q: string) => {
      const seq = ++searchSeqRef.current;
      setLoadingProducts(true);
      setErrorProducts(null);
      try {
        const res = await fetch(
          `/api/catalog/products?q=${encodeURIComponent(q)}&warehouseId=${warehouseId}`,
        );
        if (!res.ok) throw new Error('No se pudo consultar el catálogo de productos.');
        const data: Product[] = await res.json();
        if (seq !== searchSeqRef.current) return;
        resultsQueryRef.current = q;
        setProducts(data);
        setHighlightedRow(0);
        if (!q.trim()) {
          saveCatalogSnapshot(warehouseId, data);
        }
      } catch (err: any) {
        if (seq !== searchSeqRef.current) return;
        const cached = loadCatalogSnapshot(warehouseId);
        if (cached.length > 0) {
          const term = q.trim().toLowerCase();
          const filtered = term
            ? cached.filter(
                (p) =>
                  p.name.toLowerCase().includes(term) ||
                  p.sku.toLowerCase().includes(term) ||
                  p.activeIngredientsSummary?.toLowerCase().includes(term),
              )
            : cached;
          resultsQueryRef.current = q;
          setProducts(filtered);
          setHighlightedRow(0);
          setErrorProducts(null);
        } else {
          setErrorProducts(err?.message || 'Error de conexión con el servidor.');
        }
      } finally {
        if (seq === searchSeqRef.current) {
          setLoadingProducts(false);
        }
      }
    },
    [warehouseId],
  );

  const branchId = currentUser?.branchId ?? 1;

  const loadPendingOrdersAndSales = useCallback(async () => {
    try {
      const [oRes, sRes] = await Promise.all([
        fetch(`/api/orders/pending?branchId=${branchId}`),
        fetch('/api/sales'),
      ]);
      if (oRes.ok) setPendingOrders(await oRes.json());
      if (sRes.ok) setRecentSales(await sRes.json());
    } catch {
      // ignore
    }
  }, [branchId]);

  useEffect(() => {
    if (prevWarehouseIdRef.current !== warehouseId) {
      prevWarehouseIdRef.current = warehouseId;
      setCart((prevCart) => {
        if (prevCart.length > 0) {
          notify('err', 'Se cambió de almacén; el carrito fue vaciado para proteger el reparto FEFO.');
        }
        return [];
      });
      setActiveOrderId(null);
      setSelectedProdForSubs(null);
      setSubstitutes([]);
      setCheckoutIdempotencyKey(generateIdempotencyKey());
    }
    loadProducts(searchQuery);
    loadPendingOrdersAndSales();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [warehouseId, dataVersion, branchId]);

  const cartTotal = computeCartTotal(cart);

  useEffect(() => {
    if (cart.length > 0) {
      setDirty(
        true,
        `Tiene ${cart.length} producto(s) en el carrito sin cobrar (${formatPEN(cartTotal)}).`,
      );
      setMeta({
        subtitle: `${cart.length} ítems · ${formatPEN(cartTotal)}${
          activeOrderId ? ` · Ped.#${activeOrderId}` : ''
        }`,
      });
    } else {
      setDirty(false);
      setMeta({ subtitle: activeOrderId ? `Pedido #${activeOrderId}` : 'Lista para vender' });
    }
  }, [cart.length, cartTotal, activeOrderId, setDirty, setMeta]);

  const cashTenderedNum = Number(cashTendered) || 0;
  const cashChangeAmount =
    paymentMethod === 'CASH' && cashTenderedNum > cartTotal ? cashTenderedNum - cartTotal : 0;

  const openCustomerHistoryModal = useCallback(async () => {
    setHistoryModalOpen(true);
    try {
      const res = await fetch(`/api/customers/${selectedCustomerId}/history`);
      if (res.ok) {
        setCustomerHistory(await res.json());
      }
    } catch {
      setCustomerHistory([]);
    }
  }, [selectedCustomerId]);

  const showSubstitutes = async (product: Product) => {
    setSelectedProdForSubs(product);
    try {
      const res = await fetch(
        `/api/catalog/products/${product.id}/substitutes?warehouseId=${warehouseId}`,
      );
      if (res.ok) {
        setSubstitutes(await res.json());
      }
    } catch {
      setSubstitutes([]);
    }
  };

  const executeAddToCart = async (
    product: Product,
    chosenPres: Presentation,
    psychoData?: {
      doctorId: number;
      prescriptionCode: string;
      patientName: string;
      patientDocNumber: string;
    },
  ) => {
    const existingIdx = cart.findIndex(
      (c) => c.product.id === product.id && c.presentation.id === chosenPres.id,
    );
    const nextQty = existingIdx >= 0 ? cart[existingIdx].quantityDisplay + 1 : 1;
    const totalBase = nextQty * chosenPres.factorBase;

    let fefoSummary = 'Calculando FEFO...';
    try {
      const res = await fetch(
        `/api/inventory/fefo-preview?warehouseId=${warehouseId}&productId=${product.id}&quantityBase=${totalBase}`,
      );
      if (res.ok) {
        const fefo = await res.json();
        fefoSummary = fefo.summaryText;
        if (!fefo.sufficient) {
          notify(
            'err',
            `Stock insuficiente para ${product.name}: quedan ${fefo.availableTotalBase} ${product.baseUnitCode} disponibles.`,
          );
          showSubstitutes(product);
          focusSearchInput();
          return;
        }
      }
    } catch {
      // ignore
    }

    if (existingIdx >= 0) {
      const updated = [...cart];
      updated[existingIdx] = {
        ...updated[existingIdx],
        quantityDisplay: nextQty,
        fefoSummary,
        ...(psychoData || {}),
      };
      setCart(updated);
    } else {
      setCart([
        ...cart,
        {
          product,
          presentation: chosenPres,
          quantityDisplay: 1,
          discountAmount: 0,
          fefoSummary,
          ...(psychoData || {}),
        },
      ]);
    }
    focusSearchInput();
  };

  const addToCart = async (product: Product, pres?: Presentation) => {
    const chosenPres =
      pres || product.presentations.find((p) => p.isDefaultSale) || product.presentations[0];
    if (!chosenPres) return;

    if (product.stockBase <= 0) {
      notify(
        'err',
        `${product.name} está AGOTADO. Mostrando sustitutos con el mismo principio activo.`,
      );
      showSubstitutes(product);
      focusSearchInput();
      return;
    }

    const existingInCart = cart.find(
      (c) => c.product.id === product.id && c.presentation.id === chosenPres.id,
    );
    if (product.isPsychotropic && (!existingInCart || !existingInCart.prescriptionCode)) {
      setPsychoPendingItem({ product, presentation: chosenPres });
      setPsychoDoctorId(masters.doctors?.[0]?.id ?? 1);
      setPsychoPrescriptionCode('');
      setPsychoPatientName('');
      setPsychoPatientDoc('');
      setPsychoModalOpen(true);
      return;
    }

    await executeAddToCart(product, chosenPres);
  };

  const updateCartItemQty = async (idx: number, nextQty: number) => {
    const item = cart[idx];
    if (!item) return;
    const q = Math.max(1, Math.floor(nextQty));
    const totalBase = q * item.presentation.factorBase;
    try {
      const res = await fetch(
        `/api/inventory/fefo-preview?warehouseId=${warehouseId}&productId=${item.product.id}&quantityBase=${totalBase}`,
      );
      if (res.ok) {
        const fefo = await res.json();
        if (!fefo.sufficient) {
          notify(
            'err',
            `Stock insuficiente en ${item.product.name}: quedan ${fefo.availableTotalBase} ${item.product.baseUnitCode}`,
          );
          return;
        }
        const next = [...cart];
        next[idx] = { ...item, quantityDisplay: q, fefoSummary: fefo.summaryText };
        setCart(next);
      } else {
        notify('err', 'No se pudo validar el stock disponible.');
      }
    } catch {
      notify('err', 'Error de conexión al validar el stock disponible.');
    }
  };

  const handleConfirmPsychotropicModal = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!psychoPendingItem) return;
    if (!psychoPrescriptionCode.trim() || !psychoPatientName.trim() || psychoPatientDoc.trim().length < 6) {
      notify(
        'err',
        'Debe ingresar el N° de Receta Médica, el DNI/CE (mín. 6 dígitos) y el Nombre del Paciente para medicamentos psicotrópicos.',
      );
      return;
    }

    if (psychoPendingItem.cartIndex !== undefined) {
      const next = [...cart];
      next[psychoPendingItem.cartIndex] = {
        ...next[psychoPendingItem.cartIndex],
        doctorId: psychoDoctorId,
        prescriptionCode: psychoPrescriptionCode.trim().toUpperCase(),
        patientName: psychoPatientName.trim().toUpperCase(),
        patientDocNumber: psychoPatientDoc.trim(),
      };
      setCart(next);
      setPsychoModalOpen(false);
      setPsychoPendingItem(null);
      focusSearchInput();
      return;
    }

    setPsychoModalOpen(false);
    const pending = psychoPendingItem;
    setPsychoPendingItem(null);
    await executeAddToCart(pending.product, pending.presentation, {
      doctorId: psychoDoctorId,
      prescriptionCode: psychoPrescriptionCode.trim().toUpperCase(),
      patientName: psychoPatientName.trim().toUpperCase(),
      patientDocNumber: psychoPatientDoc.trim(),
    });
  };

  const handleCreateOrder = async () => {
    if (cart.length === 0) {
      notify('err', 'Agregue al menos un medicamento para generar el Ticket de Preventa.');
      focusSearchInput();
      return;
    }
    const orderBody = {
      branchId,
      warehouseId,
      customerId: selectedCustomerId,
      sellerId: currentUser?.id ?? 1,
      items: cart.map((c) => ({
        productId: c.product.id,
        presentationId: c.presentation.id,
        quantityDisplay: c.quantityDisplay,
        discountAmount: c.discountAmount,
      })),
    };
    try {
      const res = await fetch('/api/orders', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(orderBody),
      });
      const data = await parseJsonSafe(res);
      if (res.ok && data) {
        notify(
          'ok',
          `Ticket de Preventa #${data.ticketNumber} enviado a Caja (sin descontar lote hasta el cobro).`,
        );
        setCart([]);
        setActiveOrderId(null);
        setCashTendered('');
        setCheckoutIdempotencyKey(generateIdempotencyKey());
        broadcastDataChange();
        focusSearchInput();
      } else {
        notify('err', data?.message || data?.detail || 'Error al registrar preventa');
      }
    } catch {
      if (typeof navigator !== 'undefined' && !navigator.onLine) {
        queueOfflineOp({
          id: `order-${Date.now()}-${Math.random().toString(36).slice(2, 7)}`,
          endpoint: '/api/orders',
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: orderBody,
          summary: `Preventa offline (${cart.length} ítems · ${formatPEN(cartTotal)})`,
        });
        setCart([]);
        setActiveOrderId(null);
        setCashTendered('');
        notify('ok', 'Sin conexión: Preventa guardada en cola local y se enviará al reconectar.');
      } else {
        notify('err', 'Error de conexión al registrar la preventa.');
      }
    }
  };

  const handleLoadOrderIntoPos = async (orderId: number) => {
    try {
      const res = await fetch(`/api/orders/${orderId}`);
      if (!res.ok) {
        const errData = await parseJsonSafe(res);
        notify('err', errData?.message || errData?.detail || 'No se pudo cargar el pedido.');
        return;
      }
      const data = await res.json();
      let catalogPool = products;
      const missingIds = (data.items || []).some(
        (row: any) => !catalogPool.some((p) => p.id === row.item.product_id),
      );
      if (missingIds) {
        const ordWh = data.order?.warehouse_id || warehouseId;
        const fullCatRes = await fetch(`/api/catalog/products?q=&warehouseId=${ordWh}`);
        if (fullCatRes.ok) {
          catalogPool = await fullCatRes.json();
        }
      }

      const loadedCart: CartItem[] = [];
      for (const row of data.items) {
        const it = row.item;
        const fefo = row.fefoPreview;
        const prod = catalogPool.find((p) => p.id === it.product_id);
        if (prod) {
          const pres =
            prod.presentations.find((pr) => pr.id === it.presentation_id) || prod.presentations[0];
          loadedCart.push({
            product: prod,
            presentation: pres,
            quantityDisplay: it.quantity_display,
            discountAmount: Number(it.discount_amount || 0),
            fefoSummary: fefo.summaryText,
          });
        }
      }
      setCart(loadedCart);
      setActiveOrderId(orderId);
      if (data.order?.customer_id) {
        setSelectedCustomerId(Number(data.order.customer_id));
      }
      setCheckoutIdempotencyKey(generateIdempotencyKey());
      setLeftView('CATALOG');
      notify('ok', `Ticket #${data.order.ticket_number} recuperado en Caja con asignación FEFO verificada.`);
      focusSearchInput();
    } catch {
      notify('err', 'Error de conexión al recuperar la preventa.');
    }
  };

  const availableCustomers = React.useMemo(() => {
    const map = new Map<number, any>();
    const add = (c: any) => {
      if (c && c.id != null) {
        map.set(Number(c.id), c);
      }
    };
    if (customerSearchQuery.trim()) {
      searchedCustomers.forEach(add);
      if (pinnedCustomer) add(pinnedCustomer);
    }
    customers.forEach(add);
    if (pinnedCustomer && !map.has(Number(pinnedCustomer.id))) {
      add(pinnedCustomer);
    }
    return Array.from(map.values());
  }, [customers, searchedCustomers, customerSearchQuery, pinnedCustomer]);

  const selectedCustomer =
    availableCustomers.find((c) => Number(c.id) === Number(selectedCustomerId)) ??
    (pinnedCustomer && Number(pinnedCustomer.id) === Number(selectedCustomerId) ? pinnedCustomer : undefined);
  const facturaNeedsRuc = needsFacturaRucWarning(docType, selectedCustomer);
  const hasExcessDiscount = hasExcessDiscountInCart(cart);

  const handleCheckoutSale = async (overrideSupervisorPin?: string) => {
    if (submittingCheckout) return;
    if (!canSell) {
      notify('err', 'Su rol no tiene permiso para cobrar ventas (POS_SELL). Genere una Preventa [F8].');
      return;
    }
    if (!hasOpenCashSession) {
      notify('err', 'No hay un turno de caja abierto. Abra un turno en "Clientes & Turno" antes de cobrar.');
      return;
    }
    if (cart.length === 0) {
      notify('err', 'El carrito de venta está vacío. Escanee o busque un medicamento (F2).');
      focusSearchInput();
      return;
    }
    if (facturaNeedsRuc) {
      notify('err', 'Para emitir FACTURA seleccione un cliente con RUC de 11 dígitos.');
      return;
    }

    const missingPsychoIdx = cart.findIndex(
      (c) =>
        c.product.isPsychotropic &&
        (!c.doctorId || !c.prescriptionCode || !c.patientName || !c.patientDocNumber || c.patientDocNumber.trim().length < 6),
    );
    if (missingPsychoIdx >= 0) {
      const item = cart[missingPsychoIdx];
      setPsychoPendingItem({
        product: item.product,
        presentation: item.presentation,
        cartIndex: missingPsychoIdx,
      });
      setPsychoDoctorId(item.doctorId || masters.doctors?.[0]?.id || 1);
      setPsychoPrescriptionCode(item.prescriptionCode || '');
      setPsychoPatientName(item.patientName || '');
      setPsychoPatientDoc(item.patientDocNumber || '');
      setPsychoModalOpen(true);
      notify('err', `Complete los datos obligatorios de receta DIGEMID para ${item.product.name}.`);
      return;
    }

    const effectivePin = (overrideSupervisorPin || '').trim();
    if (hasExcessDiscount && !effectivePin) {
      setDiscountSupervisorPin('');
      setDiscountPinModalOpen(true);
      return;
    }

    let paymentsPayload: Array<{
      paymentMethod: string;
      amount: number;
      cashReceived: number;
      cashChange: number;
      referenceCode?: string | null;
    }>;

    const roundedTotal = Math.round(cartTotal * 100) / 100;
    if (mixedPaymentMode) {
      const parsed = mixedPayments
        .map((mp) => ({
          paymentMethod: mp.paymentMethod,
          amount: Math.round(Number(mp.amount || 0) * 100) / 100,
          referenceCode: mp.referenceCode?.trim() || null,
        }))
        .filter((mp) => mp.amount > 0);

      if (parsed.length === 0) {
        notify('err', 'Ingrese al menos un monto válido en los pagos mixtos.');
        return;
      }
      const sum = Math.round(parsed.reduce((acc, p) => acc + p.amount, 0) * 100) / 100;
      if (Math.abs(sum - roundedTotal) > 0.005) {
        notify(
          'err',
          `Los pagos mixtos (${formatPEN(sum)}) deben coincidir exactamente con el total (${formatPEN(roundedTotal)}).`,
        );
        return;
      }
      paymentsPayload = parsed.map((p) => ({
        paymentMethod: p.paymentMethod,
        amount: p.amount,
        cashReceived: p.amount,
        cashChange: 0,
        referenceCode: p.referenceCode,
      }));
    } else {
      if (paymentMethod === 'CASH' && cashTendered.trim() !== '' && cashTenderedNum < roundedTotal) {
        notify('err', `El efectivo recibido (${formatPEN(cashTenderedNum)}) es menor al total (${formatPEN(roundedTotal)}).`);
        return;
      }
      const roundedChange = Math.round(cashChangeAmount * 100) / 100;
      paymentsPayload = [
        {
          paymentMethod,
          amount: roundedTotal,
          cashReceived:
            paymentMethod === 'CASH' && cashTenderedNum >= roundedTotal ? cashTenderedNum : roundedTotal,
          cashChange: roundedChange,
          referenceCode:
            paymentMethod !== 'CASH' && paymentMethod !== 'CREDIT' ? paymentReference.trim() || null : null,
        },
      ];
    }

    setSubmittingCheckout(true);
    const saleBody = {
      branchId,
      warehouseId,
      cashSessionId: activeCashSession?.id ?? null,
      orderId: activeOrderId,
      docType,
      customerId: selectedCustomerId,
      sellerId: currentUser?.id ?? 1,
      cashierId: currentUser?.id ?? 1,
      idempotencyKey: checkoutIdempotencyKey,
      supervisorPin: effectivePin || null,
      supervisorUsername: discountSupervisorUsername.trim() || null,
      items: cart.map((c) => ({
        productId: c.product.id,
        presentationId: c.presentation.id,
        quantityDisplay: c.quantityDisplay,
        discountAmount: c.discountAmount,
        doctorId: c.doctorId,
        prescriptionCode: c.prescriptionCode,
        patientName: c.patientName,
        patientDocNumber: c.patientDocNumber,
      })),
      payments: paymentsPayload,
    };
    try {
      const res = await fetch('/api/sales', {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          'Idempotency-Key': checkoutIdempotencyKey,
        },
        body: JSON.stringify(saleBody),
      });
      const data = await parseJsonSafe(res);
      if (res.ok && data) {
        notify(
          'ok',
          `Comprobante ${data.documentNumber} emitido (${formatPEN(data.total)}) — Lotes FEFO descontados.`,
        );
        setCart([]);
        setActiveOrderId(null);
        setCashTendered('');
        setPaymentReference('');
        setDiscountPinModalOpen(false);
        setDiscountSupervisorPin('');
        setDiscountSupervisorUsername('');
        setMixedPaymentMode(false);
        setMixedPayments([
          { id: 'mp-cash', paymentMethod: 'CASH', amount: '', referenceCode: '' },
          { id: 'mp-yape', paymentMethod: 'YAPE', amount: '', referenceCode: '' },
        ]);
        setCheckoutIdempotencyKey(generateIdempotencyKey());
        broadcastDataChange();
        if (autoPrintTicket && data.id) {
          setTicketSaleId(Number(data.id));
        } else {
          focusSearchInput();
        }
      } else {
        notify('err', data?.message || data?.detail || 'Error al procesar venta');
      }
    } catch {
      if (typeof navigator !== 'undefined' && !navigator.onLine) {
        queueOfflineOp({
          id: checkoutIdempotencyKey,
          endpoint: '/api/sales',
          method: 'POST',
          headers: {
            'Content-Type': 'application/json',
            'Idempotency-Key': checkoutIdempotencyKey,
          },
          body: saleBody,
          summary: `${docType} offline (${cart.length} ítems · ${formatPEN(cartTotal)})`,
        });
        setCart([]);
        setActiveOrderId(null);
        setCashTendered('');
        setPaymentReference('');
        setDiscountPinModalOpen(false);
        setDiscountSupervisorPin('');
        setDiscountSupervisorUsername('');
        setCheckoutIdempotencyKey(generateIdempotencyKey());
        notify('ok', 'Sin conexión: la venta quedó guardada y se enviará automáticamente al volver la red.');
      } else {
        notify('err', 'Error de conexión con el servidor al cobrar. Puede reintentar sin duplicar la venta.');
      }
    } finally {
      setSubmittingCheckout(false);
    }
  };

  const handleConfirmCreditNote = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!ncModalSale) return;
    if (!ncSupervisorPin.trim()) {
      notify('err', 'Ingrese el PIN de Supervisor para autorizar la Nota de Crédito.');
      return;
    }
    try {
      const res = await fetch(`/api/sales/${ncModalSale.id}/credit-note`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          supervisorPin: ncSupervisorPin.trim(),
          supervisorUsername: ncSupervisorUsername.trim() || null,
          reasonCode: ncReasonCode,
          reason: ncReasonText.trim(),
        }),
      });
      const data = await parseJsonSafe(res);
      if (res.ok && data) {
        notify(
          'ok',
          `Nota de Crédito ${data.creditNoteDocument} emitida. Se devolvieron las unidades exactas a ${data.lotsRestored} lote(s).`,
        );
        setNcModalSale(null);
        setNcSupervisorPin('');
        setNcSupervisorUsername('');
        broadcastDataChange();
      } else {
        notify('err', data?.message || data?.detail || 'No se pudo emitir la Nota de Crédito');
      }
    } catch {
      notify('err', 'Error de conexión al emitir la Nota de Crédito.');
    }
  };

  // Atajos de teclado exclusivos de la ventana POS activa
  useEffect(() => {
    if (!isActive) return;
    const anyModalOpen =
      psychoModalOpen ||
      historyModalOpen ||
      ncModalSale !== null ||
      ticketSaleId !== null ||
      discountPinModalOpen;
    const handler = (e: KeyboardEvent) => {
      if (anyModalOpen) return;
      if (e.key === 'F2') {
        e.preventDefault();
        setLeftView('CATALOG');
        focusSearchInput();
      } else if (e.key === 'F6') {
        e.preventDefault();
        openCustomerHistoryModal();
      } else if (e.key === 'F8') {
        e.preventDefault();
        handleCreateOrder();
      } else if (e.key === 'F12') {
        e.preventDefault();
        if (hasOpenCashSession && !submittingCheckout) {
          handleCheckoutSale();
        } else if (!hasOpenCashSession) {
          notify('err', 'No hay turno de caja abierto para cobrar.');
        }
      } else if (e.key === 'Escape') {
        if (selectedProdForSubs) {
          e.preventDefault();
          setSelectedProdForSubs(null);
          setSubstitutes([]);
        } else if (searchQuery) {
          e.preventDefault();
          setSearchQuery('');
          loadProducts('');
        }
      }
    };
    window.addEventListener('keydown', handler);
    return () => window.removeEventListener('keydown', handler);
  });

  const expiring30Count = products.filter(
    (p) => p.activeLots?.[0] && p.activeLots[0].daysToExpire <= 30,
  ).length;
  const lowStockCount = products.filter((p) => p.stockBase <= p.minStock).length;
  const psychoCount = products.filter((p) => p.isPsychotropic).length;

  const filteredProducts = products.filter((p) => {
    if (catalogFilter === 'EXPIRING_30') {
      return Boolean(p.activeLots?.[0] && p.activeLots[0].daysToExpire <= 30);
    }
    if (catalogFilter === 'LOW_STOCK') {
      return p.stockBase <= p.minStock;
    }
    if (catalogFilter === 'PSYCHOTROPIC') {
      return p.isPsychotropic;
    }
    return true;
  });

  const mixedSum = Math.round(
    mixedPayments.reduce((acc, p) => acc + (Number(p.amount) > 0 ? Number(p.amount) : 0), 0) * 100,
  ) / 100;
  const mixedRemaining = Math.round((cartTotal - mixedSum) * 100) / 100;

  useEffect(() => {
    if (!pendingEnterRef.current) return;
    if (resultsQueryRef.current !== searchQuery) return;
    pendingEnterRef.current = false;
    if (filteredProducts.length === 1) {
      addToCart(filteredProducts[0]);
    } else if (filteredProducts.length > 0 && filteredProducts[highlightedRow]) {
      addToCart(filteredProducts[highlightedRow]);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [products, searchQuery]);

  useEffect(() => {
    rowRefs.current[highlightedRow]?.scrollIntoView({ block: 'nearest' });
  }, [highlightedRow]);

  useEffect(() => {
    return () => {
      if (undoTimerRef.current) {
        window.clearTimeout(undoTimerRef.current);
      }
    };
  }, []);

  const handleSearchKeyDown = (e: React.KeyboardEvent<HTMLInputElement>) => {
    if (e.key === 'Enter') {
      e.preventDefault();
      if (resultsQueryRef.current !== searchQuery) {
        pendingEnterRef.current = true;
        return;
      }
      pendingEnterRef.current = false;
      const targetProd = filteredProducts[highlightedRow];
      if (targetProd) {
        addToCart(targetProd);
      }
      return;
    }
    if (filteredProducts.length === 0) return;
    if (e.key === 'ArrowDown') {
      e.preventDefault();
      setHighlightedRow((prev) => (prev + 1) % filteredProducts.length);
    } else if (e.key === 'ArrowUp') {
      e.preventDefault();
      setHighlightedRow((prev) => (prev - 1 + filteredProducts.length) % filteredProducts.length);
    }
  };

  return (
    <div className="h-full min-h-0 flex flex-col p-3 overflow-auto lg:overflow-hidden bg-transparent">
      <div className="flex-1 min-h-0 grid grid-cols-1 lg:grid-cols-12 gap-3">
        {/* COLUMNA IZQUIERDA (7 cols): KPIs clinicos + Buscador + Filtros + Tabla */}
        <div className="lg:col-span-7 min-h-0 flex flex-col gap-2.5">
          {/* KPIs compactos estilo referencia */}
          {leftView === 'CATALOG' && (
            <div className="shrink-0 grid grid-cols-3 gap-2">
              <button
                type="button"
                onClick={() => {
                  setCatalogFilter('ALL');
                  setHighlightedRow(0);
                }}
                className={`p-2.5 rounded-xl border text-left transition-colors ${
                  catalogFilter === 'ALL'
                    ? 'bg-[var(--surface-tint)] border-brand-300 dark:border-brand-700'
                    : 'bg-[var(--surface-tint)]/60 border-[var(--surface-border)] hover:border-brand-300'
                }`}
              >
                <div className="text-[11px] font-medium text-slate-600 dark:text-slate-400">
                  Claves activas
                </div>
                <div className="flex items-baseline justify-between mt-0.5">
                  <span className="text-lg font-extrabold text-slate-900 dark:text-white tabular-nums">
                    {products.length}
                  </span>
                  <span className="text-[10px] font-semibold text-teal-700 dark:text-teal-400">
                    FEFO activo
                  </span>
                </div>
              </button>

              <button
                type="button"
                onClick={() => {
                  setCatalogFilter(catalogFilter === 'EXPIRING_30' ? 'ALL' : 'EXPIRING_30');
                  setHighlightedRow(0);
                }}
                className={`p-2.5 rounded-xl border text-left transition-colors ${
                  catalogFilter === 'EXPIRING_30'
                    ? 'bg-amber-50 dark:bg-amber-950/40 border-amber-400'
                    : 'bg-[var(--surface-tint)]/60 border-[var(--surface-border)] hover:border-amber-300'
                }`}
              >
                <div className="text-[11px] font-medium text-slate-600 dark:text-slate-400">
                  Por vencer (≤30d)
                </div>
                <div className="flex items-baseline justify-between mt-0.5">
                  <span className="text-lg font-extrabold text-slate-900 dark:text-white tabular-nums">
                    {expiring30Count}
                  </span>
                  <span className="text-[10px] font-semibold text-amber-700 dark:text-amber-400">
                    Prioridad salida
                  </span>
                </div>
              </button>

              <button
                type="button"
                onClick={() => {
                  setCatalogFilter(catalogFilter === 'LOW_STOCK' ? 'ALL' : 'LOW_STOCK');
                  setHighlightedRow(0);
                }}
                className={`p-2.5 rounded-xl border text-left transition-colors ${
                  catalogFilter === 'LOW_STOCK'
                    ? 'bg-red-50 dark:bg-red-950/40 border-red-400'
                    : 'bg-[var(--surface-tint)]/60 border-[var(--surface-border)] hover:border-red-300'
                }`}
              >
                <div className="text-[11px] font-medium text-slate-600 dark:text-slate-400">
                  Stock crítico
                </div>
                <div className="flex items-baseline justify-between mt-0.5">
                  <span className="text-lg font-extrabold text-slate-900 dark:text-white tabular-nums">
                    {lowStockCount}
                  </span>
                  <span className="text-[10px] font-semibold text-brand-600 dark:text-brand-400">
                    Reorden
                  </span>
                </div>
              </button>
            </div>
          )}

          {/* Barra superior única: Buscador F2 + Filtros rápidos + Conmutador segmentado */}
          <div className="shrink-0 bg-white dark:bg-slate-800/90 border border-[var(--surface-border)] rounded-xl p-2 flex flex-wrap items-center gap-2">
            <div className="relative flex-1 min-w-[210px]">
              <Search className="w-4 h-4 text-slate-400 absolute left-3 top-1/2 -translate-y-1/2" />
              <input
                ref={searchInputRef}
                type="text"
                value={searchQuery}
                onFocus={() => setLeftView('CATALOG')}
                onKeyDown={handleSearchKeyDown}
                onChange={(e) => {
                  setLeftView('CATALOG');
                  setSearchQuery(e.target.value);
                  loadProducts(e.target.value);
                }}
                placeholder="[F2] Escanear código o buscar medicamento, DCI, laboratorio..."
                aria-label="Buscar medicamento"
                className="w-full bg-[var(--surface-tint)]/60 dark:bg-slate-900 border border-[var(--surface-border)] focus:border-brand-600 focus:bg-white rounded-lg pl-9 pr-16 py-1.5 text-sm text-slate-900 dark:text-white placeholder:text-slate-400 focus:outline-none focus:ring-2 focus:ring-brand-500/20"
              />
              {searchQuery && (
                <button
                  type="button"
                  onClick={() => {
                    setSearchQuery('');
                    loadProducts('');
                    focusSearchInput();
                  }}
                  className="absolute right-2 top-1/2 -translate-y-1/2 px-2 py-0.5 text-[11px] font-medium rounded bg-slate-200 hover:bg-slate-300 dark:bg-slate-700 text-slate-700 dark:text-slate-200"
                >
                  Limpiar
                </button>
              )}
            </div>

            {leftView === 'CATALOG' && (
              <>
                <select
                  aria-label="Filtrar catálogo"
                  value={catalogFilter}
                  onChange={(e) => {
                    setCatalogFilter(e.target.value as any);
                    setHighlightedRow(0);
                  }}
                  className="xl:hidden rounded-lg border border-[var(--surface-border)] bg-white dark:bg-slate-900 px-2 py-1 text-xs font-semibold text-slate-700 dark:text-slate-200"
                >
                  <option value="ALL">Todos</option>
                  <option value="EXPIRING_30">Por vencer (≤30d)</option>
                  <option value="LOW_STOCK">Stock bajo</option>
                  <option value="PSYCHOTROPIC">Psicotrópicos ({psychoCount})</option>
                </select>
                <div className="hidden xl:flex items-center gap-1 text-[11px]">
                {(
                  [
                    { key: 'ALL', label: 'Todos' },
                    { key: 'EXPIRING_30', label: '≤30d' },
                    { key: 'LOW_STOCK', label: 'Stock bajo' },
                    { key: 'PSYCHOTROPIC', label: `Psicotróp. (${psychoCount})` },
                  ] as const
                ).map((f) => (
                  <button
                    key={f.key}
                    type="button"
                    onClick={() => {
                      setCatalogFilter(f.key);
                      setHighlightedRow(0);
                    }}
                    className={`px-2 py-1 rounded-md border font-semibold transition-colors ${
                      catalogFilter === f.key
                        ? 'bg-brand-600 text-white border-brand-700'
                        : 'bg-white dark:bg-slate-900 text-slate-600 dark:text-slate-300 border-[var(--surface-border)] hover:bg-[var(--surface-tint)]'
                    }`}
                  >
                    {f.label}
                  </button>
                ))}
                </div>
              </>
            )}

            {/* Conmutador limpio de 3 vistas */}
            <div className="inline-flex items-center p-0.5 rounded-lg bg-[var(--surface-tint)] dark:bg-slate-900 border border-[var(--surface-border)] text-xs">
              <button
                type="button"
                onClick={() => {
                  setLeftView('CATALOG');
                  focusSearchInput();
                }}
                className={`px-2.5 py-1 rounded-md font-semibold transition-colors ${
                  leftView === 'CATALOG'
                    ? 'bg-white dark:bg-slate-800 text-brand-700 dark:text-white shadow-sm'
                    : 'text-slate-600 dark:text-slate-400 hover:text-slate-900'
                }`}
              >
                Catálogo ({filteredProducts.length})
              </button>
              <button
                type="button"
                onClick={() => setLeftView('ORDERS')}
                className={`px-2.5 py-1 rounded-md font-semibold transition-colors inline-flex items-center gap-1.5 ${
                  leftView === 'ORDERS'
                    ? 'bg-white dark:bg-slate-800 text-brand-700 dark:text-white shadow-sm'
                    : 'text-slate-600 dark:text-slate-400 hover:text-slate-900'
                }`}
              >
                <ClipboardList className="w-3.5 h-3.5" />
                Preventas
                {pendingOrders.length > 0 && (
                  <span className="px-1.5 py-0 rounded-full text-[10px] font-bold bg-amber-100 text-amber-900 dark:bg-amber-900 dark:text-amber-200 tabular-nums">
                    {pendingOrders.length}
                  </span>
                )}
              </button>
              <button
                type="button"
                onClick={() => setLeftView('RECEIPTS')}
                className={`px-2.5 py-1 rounded-md font-semibold transition-colors inline-flex items-center gap-1.5 ${
                  leftView === 'RECEIPTS'
                    ? 'bg-white dark:bg-slate-800 text-brand-700 dark:text-white shadow-sm'
                    : 'text-slate-600 dark:text-slate-400 hover:text-slate-900'
                }`}
              >
                <Receipt className="w-3.5 h-3.5" />
                Comprobantes
              </button>
            </div>
          </div>

          {/* VISTA 1: CATÁLOGO (Ocupa 100% del alto restante) */}
          {leftView === 'CATALOG' && (
            <div className="flex-1 min-h-0 bg-white dark:bg-slate-800/90 border border-[var(--surface-border)] rounded-xl flex flex-col overflow-hidden">
              {errorProducts ? (
                <div className="p-4">
                  <ErrorState message={errorProducts} onRetry={() => loadProducts(searchQuery)} />
                </div>
              ) : (
                <div className="flex-1 overflow-y-auto">
                  <table className="w-full text-left border-collapse text-xs">
                    <thead className="sticky top-0 z-10 bg-[var(--surface-tint)] dark:bg-slate-800/95 border-b border-[var(--surface-border)] text-slate-600 dark:text-slate-300 uppercase text-[11px]">
                      <tr>
                        <th className="py-2.5 px-3 font-semibold">SKU / Lote</th>
                        <th className="py-2.5 px-3 font-semibold">Medicamento / DCI</th>
                        <th className="py-2.5 px-3 text-right font-semibold">Stock / Venc.</th>
                        <th className="py-2.5 px-3 text-right font-semibold">Presentaciones</th>
                      </tr>
                    </thead>
                    <tbody className="divide-y divide-slate-100 dark:divide-slate-700/70">
                      {loadingProducts ? (
                        <SkeletonRows cols={4} rows={6} />
                      ) : filteredProducts.length === 0 ? (
                        <tr>
                          <td colSpan={4} className="py-12 text-center text-slate-500 dark:text-slate-400">
                            No se encontraron medicamentos para los criterios actuales.
                          </td>
                        </tr>
                      ) : (
                        filteredProducts.map((p, idx) => {
                          const firstLot = p.activeLots?.[0];
                          const isSelected = idx === highlightedRow;
                          const isOut = p.stockBase <= 0;
                          const isLow = !isOut && p.stockBase <= p.minStock;
                          const showUrgentBadge =
                            firstLot && firstLot.semaphore !== 'VERDE';

                          return (
                            <tr
                              key={p.id}
                              ref={(el) => {
                                rowRefs.current[idx] = el;
                              }}
                              onClick={() => setHighlightedRow(idx)}
                              className={`transition-colors duration-75 ${
                                isSelected
                                  ? 'bg-brand-50/75 dark:bg-brand-900/25'
                                  : 'hover:bg-[var(--surface-tint)]/55 dark:hover:bg-slate-800/40'
                              }`}
                            >
                              {/* Col 0: SKU / Lote estilo referencia */}
                              <td className="py-2.5 px-3 align-middle whitespace-nowrap font-mono">
                                <div className="text-[11px] font-bold text-slate-800 dark:text-slate-100">
                                  {p.sku}
                                </div>
                                <div className="text-[10px] text-slate-500 dark:text-slate-400">
                                  {firstLot ? firstLot.lotCode : 'SIN LOTE'}
                                </div>
                              </td>

                              {/* Col 1: Medicamento + Metadatos limpios */}
                              <td className="py-2.5 px-3 align-middle">
                                <div className="flex flex-wrap items-center gap-1.5">
                                  <span className="text-[13px] font-semibold text-slate-900 dark:text-white leading-snug">
                                    {p.name}
                                  </span>
                                  {p.isPsychotropic && <PsychotropicBadge />}
                                </div>
                                <div className="text-[11px] text-slate-500 dark:text-slate-400 mt-0.5 flex flex-wrap items-center gap-x-2 gap-y-0.5">
                                  <span className="font-medium text-brand-700 dark:text-brand-300">
                                    {p.activeIngredientsSummary || 'Sin DCI'}
                                  </span>
                                  <span>· {p.laboratoryName}</span>
                                  {p.shelfLocation && (
                                    <span className="font-mono text-slate-400">{p.shelfLocation}</span>
                                  )}
                                  <button
                                    type="button"
                                    onClick={(e) => {
                                      e.stopPropagation();
                                      showSubstitutes(p);
                                    }}
                                    className="inline-flex items-center gap-0.5 text-brand-600 dark:text-brand-300 hover:underline font-medium"
                                  >
                                    <ArrowRightLeft className="w-3 h-3" />
                                    Sustitutos
                                  </button>
                                </div>
                              </td>

                              {/* Col 2: Stock y Vencimiento FEFO */}
                              <td className="py-2.5 px-3 text-right align-middle whitespace-nowrap">
                                <div
                                  className={`text-xs font-bold tabular-nums ${
                                    isOut
                                      ? 'text-red-700 dark:text-red-400'
                                      : isLow
                                        ? 'text-amber-700 dark:text-amber-300'
                                        : 'text-slate-800 dark:text-slate-200'
                                  }`}
                                >
                                  {isOut
                                    ? 'AGOTADO (0)'
                                    : `${p.stockBase} ${p.baseUnitCode}${isLow ? ' (Bajo)' : ''}`}
                                </div>
                                {firstLot ? (
                                  <div className="mt-0.5 flex flex-col items-end gap-0.5">
                                    <span className="text-[11px] font-mono text-slate-500 dark:text-slate-400 tabular-nums">
                                      {formatDatePE(firstLot.expirationDate)}
                                    </span>
                                    {showUrgentBadge ? (
                                      <SemaphoreBadge
                                        semaphore={firstLot.semaphore}
                                        days={firstLot.daysToExpire}
                                      />
                                    ) : (
                                      <span className="inline-flex items-center px-1.5 py-0.5 text-[10px] font-semibold rounded border bg-emerald-50 text-emerald-700 border-emerald-200 dark:bg-emerald-950/60 dark:text-emerald-300 dark:border-emerald-800">
                                        Vigente
                                      </span>
                                    )}
                                  </div>
                                ) : (
                                  <span className="text-[11px] text-red-600 font-semibold">
                                    Sin lotes vigentes
                                  </span>
                                )}
                              </td>

                              {/* Col 3: Presentaciones limpias */}
                              <td className="py-2.5 px-3 text-right align-middle">
                                <div className="flex flex-wrap justify-end gap-1.5">
                                  {p.presentations?.map((pr) => {
                                    const disabled = p.stockBase < pr.factorBase;
                                    return (
                                      <button
                                        key={pr.id}
                                        type="button"
                                        disabled={disabled}
                                        onClick={(e) => {
                                          e.stopPropagation();
                                          addToCart(p, pr);
                                        }}
                                        className={`px-2.5 py-1.5 rounded-lg border text-xs transition-colors flex flex-col items-end min-w-[74px] ${
                                          disabled
                                            ? 'bg-slate-50 text-slate-400 border-slate-200 dark:bg-slate-800/40 dark:text-slate-600 dark:border-slate-800 cursor-not-allowed'
                                            : pr.isDefaultSale
                                              ? 'bg-brand-50/70 hover:bg-brand-600 text-brand-900 hover:text-white border-brand-300 hover:border-brand-700 dark:bg-brand-900/40 dark:text-brand-100 dark:border-brand-700 dark:hover:bg-brand-600'
                                              : 'bg-white hover:bg-slate-50 hover:border-brand-500 text-slate-800 border-slate-200 dark:bg-slate-900 dark:hover:bg-slate-700 dark:text-slate-100 dark:border-slate-700'
                                        }`}
                                      >
                                        <span className="text-[10px] font-semibold opacity-80">
                                          {pr.unitCode} ×{pr.factorBase}
                                        </span>
                                        <span className="font-bold tabular-nums">
                                          {formatPEN(pr.priceInclIgv)}
                                        </span>
                                      </button>
                                    );
                                  })}
                                </div>
                              </td>
                            </tr>
                          );
                        })
                      )}
                    </tbody>
                  </table>
                </div>
              )}

              {/* Pie discreto con indicador de teclado */}
              <div className="shrink-0 px-3 py-1.5 bg-slate-50 dark:bg-slate-800/60 border-t border-slate-100 dark:border-slate-700 flex items-center justify-between text-[11px] text-slate-500 dark:text-slate-400">
                <span>
                  Use <kbd className="px-1 bg-white dark:bg-slate-900 border rounded font-mono">↑</kbd>{' '}
                  <kbd className="px-1 bg-white dark:bg-slate-900 border rounded font-mono">↓</kbd> y{' '}
                  <kbd className="px-1 bg-white dark:bg-slate-900 border rounded font-mono">Enter</kbd> para agregar rápido
                </span>
                <span>FEFO automático activo</span>
              </div>
            </div>
          )}

          {/* VISTA 2: PREVENTAS PENDIENTES */}
          {leftView === 'ORDERS' && (
            <div className="flex-1 min-h-0 bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl p-4 flex flex-col gap-3 overflow-hidden">
              <div className="flex flex-wrap items-center justify-between gap-2 border-b border-slate-100 dark:border-slate-700 pb-2.5">
                <div>
                  <h3 className="text-sm font-bold text-slate-900 dark:text-white">
                    Pedidos de Preventa Pendientes ({pendingOrders.length})
                  </h3>
                  <p className="text-[11px] text-slate-500">
                    Las preventas no reservan lotes hasta pasar por caja.
                  </p>
                </div>
                <form
                  onSubmit={(e) => {
                    e.preventDefault();
                    const found = pendingOrders.find(
                      (o) =>
                        String(o.ticket_number).includes(ticketLookup.trim()) ||
                        String(o.id) === ticketLookup.trim(),
                    );
                    if (found) {
                      handleLoadOrderIntoPos(found.id);
                      setTicketLookup('');
                    } else {
                      notify('err', `No se encontró el ticket pendiente #${ticketLookup}`);
                    }
                  }}
                  className="flex items-center gap-1.5"
                >
                  <input
                    type="text"
                    value={ticketLookup}
                    onChange={(e) => setTicketLookup(e.target.value)}
                    placeholder="Buscar Ticket #0001"
                    className="w-36 bg-slate-50 dark:bg-slate-900 border border-slate-300 dark:border-slate-700 rounded-lg px-2.5 py-1.5 text-xs font-mono"
                  />
                  <button
                    type="submit"
                    className="px-3 py-1.5 rounded-lg bg-brand-600 hover:bg-brand-700 text-white text-xs font-bold"
                  >
                    Cargar a Caja
                  </button>
                </form>
              </div>

              <div className="flex-1 overflow-y-auto">
                {pendingOrders.length === 0 ? (
                  <div className="py-12 text-center text-xs text-slate-500">
                    No hay pedidos de preventa pendientes. Use <b>[F8] Preventa</b> desde el carrito para generar uno.
                  </div>
                ) : (
                  <div className="grid grid-cols-1 sm:grid-cols-2 md:grid-cols-3 gap-2.5">
                    {pendingOrders.map((o) => (
                      <button
                        key={o.id}
                        type="button"
                        onClick={() => handleLoadOrderIntoPos(o.id)}
                        className="p-3 rounded-xl bg-slate-50 hover:bg-brand-50/70 dark:bg-slate-900 dark:hover:bg-slate-700 border border-slate-200 hover:border-brand-300 dark:border-slate-700 text-left transition-colors"
                      >
                        <div className="flex items-center justify-between">
                          <span className="font-mono text-xs font-bold text-brand-700 dark:text-brand-300">
                            TICKET #{o.ticket_number}
                          </span>
                          <span className="text-[11px] text-slate-500">{o.item_count} ítem(s)</span>
                        </div>
                        <div className="text-xs font-semibold text-slate-800 dark:text-slate-200 truncate mt-1">
                          {o.customer_name}
                        </div>
                        <div className="text-sm font-extrabold text-slate-900 dark:text-white tabular-nums mt-1">
                          {formatPEN(o.total)}
                        </div>
                      </button>
                    ))}
                  </div>
                )}
              </div>
            </div>
          )}

          {/* VISTA 3: ÚLTIMOS COMPROBANTES Y ANULACIÓN / NC */}
          {leftView === 'RECEIPTS' && (
            <div className="flex-1 min-h-0 bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl p-4 flex flex-col gap-3 overflow-hidden">
              <div className="border-b border-slate-100 dark:border-slate-700 pb-2">
                <h3 className="text-sm font-bold text-slate-900 dark:text-white">
                  Últimos Comprobantes Emitidos (Trazabilidad FEFO y Notas de Crédito)
                </h3>
              </div>
              <div className="flex-1 overflow-y-auto divide-y divide-slate-100 dark:divide-slate-700 text-xs">
                {recentSales.length === 0 ? (
                  <p className="py-12 text-center text-slate-500">Aún no hay comprobantes emitidos.</p>
                ) : (
                  recentSales.map((s) => (
                    <div key={s.id} className="py-2.5 flex items-center justify-between gap-3">
                      <div>
                        <div className="font-bold text-slate-900 dark:text-white tabular-nums flex items-center gap-2">
                          <span className="font-mono">
                            {s.doc_type} {s.full_document}
                          </span>
                          <span className="text-emerald-700 dark:text-emerald-400">
                            {formatPEN(s.total)}
                          </span>
                          {s.status === 'CREDITED' && (
                            <span className="px-1.5 py-0.5 text-[10px] bg-red-100 text-red-800 dark:bg-red-900 dark:text-red-200 rounded font-bold">
                              ANULADO / NC
                            </span>
                          )}
                        </div>
                        <div className="text-[11px] text-slate-500 dark:text-slate-400 mt-0.5">
                          {s.customer_name} ·{' '}
                          <span className="font-mono">Lotes: {s.lots_consumed_summary || 'N/A'}</span>
                        </div>
                      </div>
                      <div className="flex items-center gap-1.5 shrink-0">
                        <button
                          type="button"
                          onClick={() => setTicketSaleId(s.id)}
                          className="px-2.5 py-1.5 rounded-lg bg-slate-50 hover:bg-brand-50 dark:bg-slate-900 dark:hover:bg-slate-700 border border-slate-300 hover:border-brand-300 text-slate-700 dark:text-slate-200 text-xs font-semibold flex items-center gap-1"
                        >
                          <Printer className="w-3.5 h-3.5 text-brand-700 dark:text-brand-400" /> Ticket 80mm
                        </button>
                        {canVoidSale && s.status === 'CONFIRMED' && s.doc_type !== 'NOTA_CREDITO' && (
                          <button
                            type="button"
                            onClick={() => {
                              setNcModalSale(s);
                              setNcReasonText('Anulación de la operación / Devolución de lotes');
                              setNcSupervisorPin('');
                            }}
                            className="px-2.5 py-1.5 rounded-lg bg-white hover:bg-red-50 dark:bg-slate-900 dark:hover:bg-red-950 border border-slate-300 hover:border-red-300 text-red-700 dark:text-red-300 text-xs font-semibold flex items-center gap-1"
                          >
                            <RotateCcw className="w-3.5 h-3.5" /> Anular / NC
                          </button>
                        )}
                      </div>
                    </div>
                  ))
                )}
              </div>
            </div>
          )}

          {/* Panel de Sustitutos (Solo aparece cuando se solicita) */}
          {selectedProdForSubs && (
            <div className="shrink-0 bg-brand-50/70 dark:bg-slate-800 border border-brand-200 dark:border-brand-700 rounded-xl p-2.5">
              <div className="flex items-center justify-between mb-1.5">
                <h3 className="text-xs font-bold text-brand-800 dark:text-brand-200 flex items-center gap-1.5">
                  <Sparkles className="w-3.5 h-3.5 text-brand-600" />
                  Alternativos con mismo principio activo ({selectedProdForSubs.activeIngredientsSummary})
                </h3>
                <button
                  type="button"
                  onClick={() => setSelectedProdForSubs(null)}
                  className="text-xs font-semibold text-slate-500 hover:text-slate-900 dark:hover:text-white"
                >
                  Cerrar ✕
                </button>
              </div>
              {substitutes.length === 0 ? (
                <p className="text-xs text-slate-600 dark:text-slate-400">
                  No se encontraron sustitutos con stock disponible.
                </p>
              ) : (
                <div className="flex flex-wrap gap-2">
                  {substitutes.map((sub) => (
                    <div
                      key={sub.id}
                      className="bg-white dark:bg-slate-900 border border-slate-200 dark:border-slate-700 rounded-lg px-2.5 py-1.5 flex items-center justify-between gap-3"
                    >
                      <div>
                        <div className="text-xs font-bold text-slate-900 dark:text-white">
                          {sub.name}
                        </div>
                        <div className="text-[11px] text-slate-500 tabular-nums">
                          {sub.laboratoryName} · Stock: <b>{sub.stockBase} {sub.baseUnitCode}</b>
                        </div>
                      </div>
                      <button
                        type="button"
                        onClick={() => addToCart(sub)}
                        className="px-2.5 py-1 bg-brand-600 hover:bg-brand-700 text-white rounded-md text-xs font-bold"
                      >
                        + Agregar
                      </button>
                    </div>
                  ))}
                </div>
              )}
            </div>
          )}
        </div>

        {/* COLUMNA DERECHA (5 cols): Caja Rápida y Cobro ocupando 100% del alto */}
        <div className="lg:col-span-5 min-h-0 flex flex-col">
          <div className="flex-1 min-h-0 bg-white dark:bg-slate-800/90 border border-[var(--surface-border)] rounded-xl p-3 flex flex-col gap-2.5">
            {/* Cabecera del Ticket */}
            <div className="shrink-0 flex items-center justify-between gap-2 pb-2 border-b border-[var(--surface-border)]">
              <div className="inline-flex p-0.5 rounded-lg bg-[var(--surface-tint)] dark:bg-slate-900 border border-[var(--surface-border)] text-xs">
                {(
                  [
                    { key: 'BOLETA', label: 'Boleta' },
                    { key: 'FACTURA', label: 'Factura' },
                    { key: 'NOTA_VENTA', label: 'N. Venta' },
                  ] as const
                ).map((dt) => (
                  <button
                    key={dt.key}
                    type="button"
                    onClick={() => setDocType(dt.key)}
                    className={`px-2.5 py-1 rounded-md font-semibold transition-colors ${
                      docType === dt.key
                        ? 'bg-white dark:bg-slate-800 text-slate-900 dark:text-white shadow-sm'
                        : 'text-slate-600 dark:text-slate-400 hover:text-slate-900'
                    }`}
                  >
                    {dt.label}
                  </button>
                ))}
              </div>

              <div className="flex items-center gap-1.5">
                {activeOrderId && (
                  <span className="px-2 py-0.5 text-[11px] font-bold bg-amber-100 text-amber-900 rounded">
                    Ped. #{activeOrderId}
                  </span>
                )}
                <button
                  type="button"
                  onClick={openCustomerHistoryModal}
                  className="px-2 py-1 rounded-md text-xs font-medium bg-slate-100 hover:bg-slate-200 dark:bg-slate-700 text-slate-700 dark:text-slate-200 inline-flex items-center gap-1"
                >
                  <History className="w-3.5 h-3.5" />
                  [F6]
                </button>
                {cart.length > 0 && (
                  <button
                    type="button"
                    onClick={() => {
                      const snapshot = { cart: [...cart], activeOrderId };
                      if (undoTimerRef.current) window.clearTimeout(undoTimerRef.current);
                      setClearedUndo(snapshot);
                      undoTimerRef.current = window.setTimeout(() => {
                        setClearedUndo(null);
                      }, 8000);
                      setCart([]);
                      setQtyDrafts({});
                      setActiveOrderId(null);
                      setCashTendered('');
                      setCheckoutIdempotencyKey(generateIdempotencyKey());
                      focusSearchInput();
                    }}
                    className="px-2 py-1 rounded-md text-xs font-medium text-red-600 hover:bg-red-50 dark:text-red-400 dark:hover:bg-red-950/60"
                  >
                    Vaciar
                  </button>
                )}
              </div>
            </div>

            {clearedUndo && (
              <div className="shrink-0 flex items-center justify-between gap-2 rounded-lg border border-amber-300 dark:border-amber-700 bg-amber-50 dark:bg-amber-950/60 px-2.5 py-1.5 text-xs text-amber-900 dark:text-amber-200">
                <span>Se vació el carrito ({clearedUndo.cart.length} ítem(s)).</span>
                <button
                  type="button"
                  onClick={() => {
                    if (undoTimerRef.current) window.clearTimeout(undoTimerRef.current);
                    setCart(clearedUndo.cart);
                    setActiveOrderId(clearedUndo.activeOrderId);
                    setClearedUndo(null);
                  }}
                  className="px-2 py-0.5 rounded bg-amber-600 hover:bg-amber-700 text-white font-bold"
                >
                  Deshacer
                </button>
              </div>
            )}

            {/* Buscador + Selector de Cliente */}
            <div className="shrink-0 space-y-1">
              <div className="flex gap-1.5">
                <input
                  type="text"
                  value={customerSearchQuery}
                  onChange={(e) => setCustomerSearchQuery(e.target.value)}
                  placeholder="Buscar cliente (DNI, RUC o nombre)..."
                  aria-label="Buscar cliente en servidor"
                  className="w-48 shrink-0 bg-slate-50 dark:bg-slate-900 border border-slate-200 dark:border-slate-700 rounded-lg px-2 py-1.5 text-xs text-slate-800 dark:text-white"
                />
                <select
                  aria-label="Cliente"
                  value={selectedCustomerId}
                  onChange={(e) => {
                    const idNum = Number(e.target.value);
                    setSelectedCustomerId(idNum);
                    const found = availableCustomers.find((c) => Number(c.id) === idNum);
                    if (found) setPinnedCustomer(found);
                  }}
                  className="flex-1 min-w-0 bg-slate-50 dark:bg-slate-900 border border-slate-200 dark:border-slate-700 rounded-lg px-2.5 py-1.5 text-xs font-medium text-slate-800 dark:text-white"
                >
                  {(customerSearchQuery.trim() ? searchedCustomers : availableCustomers).map((c) => (
                    <option key={c.id} value={c.id}>
                      {c.doc_number} — {c.full_name}
                    </option>
                  ))}
                  {customerSearchQuery.trim() && searchedCustomers.length === 0 && (
                    <option value={selectedCustomerId}>
                      Sin resultados para "{customerSearchQuery.trim()}"
                    </option>
                  )}
                </select>
              </div>
              {facturaNeedsRuc && (
                <div className="rounded-md bg-amber-50 dark:bg-amber-950/50 border border-amber-300 dark:border-amber-700 px-2 py-1 text-xs font-semibold text-amber-800 dark:text-amber-300">
                  Advertencia SUNAT: La Factura requiere un cliente con RUC de 11 dígitos.
                </div>
              )}
            </div>

            {/* Lista del Carrito con espacio amplio */}
            <div className="flex-1 min-h-0 overflow-y-auto divide-y divide-slate-100 dark:divide-slate-700/80 border-y border-slate-100 dark:border-slate-700">
              {cart.length === 0 ? (
                <div className="h-full flex flex-col items-center justify-center py-8 text-center text-xs text-slate-400">
                  <ShoppingCart className="w-8 h-8 text-slate-300 dark:text-slate-600 mb-2" />
                  <p className="font-semibold text-slate-500 dark:text-slate-400">
                    Ticket sin productos
                  </p>
                  <p className="mt-0.5">
                    Busque a la izquierda o presione <kbd className="px-1 border rounded">Enter</kbd> para añadir.
                  </p>
                </div>
              ) : (
                cart.map((item, idx) => {
                  const itemKey = `${item.product.id}-${item.presentation.id}${item.prescriptionCode ? `-${item.prescriptionCode}` : ''}`;
                  const lineSubtotal =
                    item.presentation.priceInclIgv * item.quantityDisplay - item.discountAmount;
                  const qtyDisplayStr = qtyDrafts[itemKey] ?? String(item.quantityDisplay);
                  const commitQtyDraft = () => {
                    const raw = qtyDrafts[itemKey];
                    if (raw === undefined) return;
                    setQtyDrafts((prev) => {
                      const next = { ...prev };
                      delete next[itemKey];
                      return next;
                    });
                    const parsed = parseInt(raw, 10);
                    if (Number.isFinite(parsed) && parsed >= 1 && parsed !== item.quantityDisplay) {
                      updateCartItemQty(idx, parsed);
                    }
                  };
                  return (
                    <div
                      key={itemKey}
                      className="py-2.5 px-1 flex flex-col gap-1.5 text-xs"
                    >
                      <div className="flex items-start justify-between gap-2">
                        <div className="font-semibold text-slate-900 dark:text-white text-[13px] leading-snug">
                          {item.product.name}
                        </div>
                        <div className="font-bold text-slate-900 dark:text-white text-sm tabular-nums shrink-0">
                          {formatPEN(lineSubtotal)}
                        </div>
                      </div>

                      <div className="flex items-center justify-between gap-2">
                        <span className="text-[11px] text-slate-500 dark:text-slate-400 tabular-nums">
                          {item.presentation.unitCode} ×{item.presentation.factorBase} ·{' '}
                          {formatPEN(item.presentation.priceInclIgv)} c/u
                        </span>

                        <div className="flex items-center gap-1">
                          <label className="text-[10px] text-slate-500 mr-0.5" title={`Desc. máx sin PIN: ${item.product.maxDiscountPct ?? 0}%`}>
                            Desc S/
                          </label>
                          <input
                            type="number"
                            step="0.10"
                            min={0}
                            value={item.discountAmount || ''}
                            placeholder="0.00"
                            onChange={(e) => {
                              const raw = Math.max(0, Number(e.target.value || 0));
                              const gross = item.presentation.priceInclIgv * item.quantityDisplay;
                              const clamped = Math.min(raw, gross);
                              setCart((prev) =>
                                prev.map((c, i) => (i === idx ? { ...c, discountAmount: clamped } : c)),
                              );
                            }}
                            className={`w-14 h-6 rounded border px-1 text-right text-[11px] font-semibold tabular-nums ${
                              item.discountAmount > 0 &&
                              (item.discountAmount / Math.max(0.01, item.presentation.priceInclIgv * item.quantityDisplay)) * 100 >
                                Number(item.product.maxDiscountPct ?? 0) + 0.001
                                ? 'border-amber-500 bg-amber-50 dark:bg-amber-950/50 text-amber-800 dark:text-amber-300'
                                : 'border-slate-300 dark:border-slate-600 bg-white dark:bg-slate-900 text-slate-900 dark:text-white'
                            }`}
                          />
                          <button
                            type="button"
                            onClick={() => {
                              setQtyDrafts((prev) => {
                                const next = { ...prev };
                                delete next[itemKey];
                                return next;
                              });
                              updateCartItemQty(idx, item.quantityDisplay - 1);
                            }}
                            aria-label="Disminuir cantidad"
                            className="w-7 h-7 rounded border border-slate-200 dark:border-slate-700 bg-slate-50 dark:bg-slate-900 flex items-center justify-center hover:bg-slate-100"
                          >
                            <Minus className="w-3 h-3" />
                          </button>
                          <input
                            type="text"
                            inputMode="numeric"
                            aria-label={`Cantidad para ${item.product.name}`}
                            value={qtyDisplayStr}
                            onFocus={(e) => e.currentTarget.select()}
                            onChange={(e) => {
                              const cleaned = e.target.value.replace(/\D/g, '');
                              setQtyDrafts((prev) => ({ ...prev, [itemKey]: cleaned }));
                            }}
                            onBlur={commitQtyDraft}
                            onKeyDown={(e) => {
                              if (e.key === 'Enter') {
                                e.preventDefault();
                                commitQtyDraft();
                                e.currentTarget.blur();
                              }
                            }}
                            className="w-12 h-7 bg-white dark:bg-slate-900 border border-slate-300 dark:border-slate-600 rounded text-center text-slate-900 dark:text-white font-bold tabular-nums"
                          />
                          <button
                            type="button"
                            onClick={() => {
                              setQtyDrafts((prev) => {
                                const next = { ...prev };
                                delete next[itemKey];
                                return next;
                              });
                              updateCartItemQty(idx, item.quantityDisplay + 1);
                            }}
                            aria-label="Aumentar cantidad"
                            className="w-7 h-7 rounded border border-slate-200 dark:border-slate-700 bg-slate-50 dark:bg-slate-900 flex items-center justify-center hover:bg-slate-100"
                          >
                            <Plus className="w-3 h-3" />
                          </button>
                          <button
                            type="button"
                            onClick={() => {
                              setCart(cart.filter((_, i) => i !== idx));
                              focusSearchInput();
                            }}
                            aria-label="Eliminar ítem"
                            className="ml-1 p-1 text-slate-400 hover:text-red-600 rounded"
                          >
                            <Trash2 className="w-3.5 h-3.5" />
                          </button>
                        </div>
                      </div>

                      <div className="text-[11px] text-slate-500 dark:text-amber-300/90 font-mono tabular-nums flex items-center justify-between">
                        <span className="truncate">FEFO: {item.fefoSummary}</span>
                        <span className="shrink-0 ml-2">
                          {item.quantityDisplay * item.presentation.factorBase} {item.product.baseUnitCode}
                        </span>
                      </div>

                      {item.product.isPsychotropic && (
                        <div className="px-2 py-1 bg-violet-50 dark:bg-violet-950/60 border border-violet-200 dark:border-violet-700 rounded-md flex items-center justify-between text-[11px]">
                          <div className="flex items-center gap-1.5 text-violet-900 dark:text-violet-200 font-medium">
                            <ShieldAlert className="w-3.5 h-3.5 text-violet-700 shrink-0" />
                            <span>
                              Receta: <b>{item.prescriptionCode || 'FALTA'}</b> · {item.patientName || 'FALTA'}
                            </span>
                          </div>
                          <button
                            type="button"
                            onClick={() => {
                              setPsychoPendingItem({
                                product: item.product,
                                presentation: item.presentation,
                                cartIndex: idx,
                              });
                              setPsychoDoctorId(item.doctorId || masters.doctors?.[0]?.id || 1);
                              setPsychoPrescriptionCode(item.prescriptionCode || '');
                              setPsychoPatientName(item.patientName || '');
                              setPsychoPatientDoc(item.patientDocNumber || '');
                              setPsychoModalOpen(true);
                            }}
                            className="text-violet-700 dark:text-violet-300 font-bold underline"
                          >
                            Editar
                          </button>
                        </div>
                      )}
                    </div>
                  );
                })
              )}
            </div>

            {/* Zona Inferior: Medio de Pago (Simple o Mixto) + Total Prominente + Botón Cobrar */}
            <div className="shrink-0 space-y-2.5 pt-2 border-t border-[var(--surface-border)]">
              <div className="flex items-center justify-between text-[11px]">
                <span className="font-semibold text-slate-600 dark:text-slate-300">
                  Medio de pago
                </span>
                <button
                  type="button"
                  onClick={() => {
                    if (!mixedPaymentMode) {
                      const half = Math.round((cartTotal / 2) * 100) / 100;
                      const rest = Math.round((cartTotal - half) * 100) / 100;
                      setMixedPayments([
                        { id: 'mp-cash', paymentMethod: 'CASH', amount: cartTotal > 0 ? half.toFixed(2) : '', referenceCode: '' },
                        { id: 'mp-yape', paymentMethod: 'YAPE', amount: cartTotal > 0 ? rest.toFixed(2) : '', referenceCode: '' },
                      ]);
                    }
                    setMixedPaymentMode(!mixedPaymentMode);
                  }}
                  className={`px-2 py-0.5 rounded-md border font-semibold transition-colors ${
                    mixedPaymentMode
                      ? 'bg-brand-600 text-white border-brand-700'
                      : 'bg-white dark:bg-slate-900 text-brand-700 dark:text-brand-300 border-[var(--surface-border)] hover:bg-[var(--surface-tint)]'
                  }`}
                >
                  {mixedPaymentMode ? 'Volver a pago único' : '+ Pago mixto'}
                </button>
              </div>

              {!mixedPaymentMode ? (
                <>
                  {/* Medios de pago en botones segmentados */}
                  <div className="grid grid-cols-3 sm:grid-cols-6 gap-1.5 text-xs">
                    {(
                      [
                        { key: 'CASH', label: 'Efectivo' },
                        { key: 'YAPE', label: 'Yape' },
                        { key: 'PLIN', label: 'Plin' },
                        { key: 'CARD_POS', label: 'Tarjeta' },
                        { key: 'TRANSFER', label: 'Transf.' },
                        { key: 'CREDIT', label: 'Crédito' },
                      ] as const
                    ).map((pm) => (
                      <button
                        key={pm.key}
                        type="button"
                        onClick={() => setPaymentMethod(pm.key)}
                        className={`py-1.5 rounded-lg border font-semibold transition-colors ${
                          paymentMethod === pm.key
                            ? 'bg-brand-100 text-brand-900 border-brand-400 dark:bg-brand-900/60 dark:text-brand-100 dark:border-brand-500'
                            : 'bg-white dark:bg-slate-900 text-slate-600 dark:text-slate-300 border-[var(--surface-border)] hover:bg-[var(--surface-tint)]'
                        }`}
                      >
                        {pm.label}
                      </button>
                    ))}
                  </div>

                  {paymentMethod !== 'CASH' && paymentMethod !== 'CREDIT' && (
                    <div className="flex items-center gap-2 text-xs">
                      <span className="text-slate-500 font-medium shrink-0">N° Op. / Ref:</span>
                      <input
                        type="text"
                        value={paymentReference}
                        onChange={(e) => setPaymentReference(e.target.value)}
                        placeholder="Opcional (ej. Yape 839201)"
                        className="flex-1 bg-[var(--surface-tint)]/50 dark:bg-slate-900 border border-[var(--surface-border)] rounded-lg px-2 py-1 text-xs"
                      />
                    </div>
                  )}

                  {paymentMethod === 'CREDIT' && (
                    <div className="rounded-lg bg-amber-50 dark:bg-amber-950/40 border border-amber-300 dark:border-amber-700 px-2.5 py-1.5 text-[11px] text-amber-900 dark:text-amber-200 flex items-center justify-between">
                      <span>Venta al Crédito (CxC):</span>
                      <span className="font-bold tabular-nums">
                        Límite: {formatPEN(selectedCustomer?.credit_limit ?? 0)} · Deuda: {formatPEN(selectedCustomer?.current_debt ?? 0)}
                      </span>
                    </div>
                  )}

                  {paymentMethod === 'CASH' && (
                    <div className="flex items-center justify-between gap-2 text-xs">
                      <div className="flex items-center gap-1.5 flex-1">
                        <span className="text-slate-500 font-medium shrink-0">Recibido:</span>
                        <input
                          type="number"
                          step="0.10"
                          value={cashTendered}
                          onChange={(e) => setCashTendered(e.target.value)}
                          placeholder={cartTotal.toFixed(2)}
                          className="w-24 bg-[var(--surface-tint)]/50 dark:bg-slate-900 border border-[var(--surface-border)] rounded-lg px-2 py-1 text-right font-bold tabular-nums"
                        />
                        <div className="hidden sm:flex items-center gap-1">
                          {[20, 50, 100].map((bill) => (
                            <button
                              key={bill}
                              type="button"
                              onClick={() => setCashTendered(String(bill))}
                              className="px-1.5 py-1 rounded bg-[var(--surface-tint)] hover:bg-brand-50 border border-[var(--surface-border)] text-[11px] font-semibold text-slate-700 dark:text-slate-200 tabular-nums"
                            >
                              S/{bill}
                            </button>
                          ))}
                        </div>
                      </div>
                      <div className="text-right">
                        <span className="text-slate-500 mr-1.5">Vuelto:</span>
                        <span className="text-sm font-extrabold text-emerald-700 dark:text-emerald-400 tabular-nums">
                          {formatPEN(cashChangeAmount)}
                        </span>
                      </div>
                    </div>
                  )}
                </>
              ) : (
                <div className="p-2.5 rounded-xl bg-[var(--surface-tint)]/60 border border-[var(--surface-border)] space-y-2 text-xs">
                  {mixedPayments.map((mp, idx) => (
                    <div key={mp.id} className="flex items-center gap-1.5">
                      <select
                        aria-label={`Medio de pago ${idx + 1}`}
                        value={mp.paymentMethod}
                        onChange={(e) => {
                          const next = [...mixedPayments];
                          next[idx] = {
                            ...next[idx],
                            paymentMethod: e.target.value as 'CASH' | 'YAPE' | 'PLIN' | 'CARD_POS' | 'TRANSFER' | 'CREDIT',
                          };
                          setMixedPayments(next);
                        }}
                        className="flex-1 bg-white dark:bg-slate-900 border border-[var(--surface-border)] rounded-lg px-2 py-1 text-xs font-semibold"
                      >
                        <option value="CASH">Efectivo</option>
                        <option value="YAPE">Yape</option>
                        <option value="PLIN">Plin</option>
                        <option value="CARD_POS">Tarjeta POS</option>
                        <option value="TRANSFER">Transferencia</option>
                        <option value="CREDIT">Crédito CxC</option>
                      </select>
                      {mp.paymentMethod !== 'CASH' && mp.paymentMethod !== 'CREDIT' && (
                        <input
                          type="text"
                          value={mp.referenceCode || ''}
                          onChange={(e) => {
                            const next = [...mixedPayments];
                            next[idx] = { ...next[idx], referenceCode: e.target.value };
                            setMixedPayments(next);
                          }}
                          placeholder="Ref."
                          className="w-20 bg-white dark:bg-slate-900 border border-[var(--surface-border)] rounded-lg px-1.5 py-1 text-[11px]"
                        />
                      )}
                      <input
                        type="number"
                        step="0.01"
                        min="0"
                        value={mp.amount}
                        onChange={(e) => {
                          const next = [...mixedPayments];
                          next[idx] = { ...next[idx], amount: e.target.value };
                          setMixedPayments(next);
                        }}
                        placeholder="0.00"
                        className="w-24 bg-white dark:bg-slate-900 border border-[var(--surface-border)] rounded-lg px-2 py-1 text-right font-mono font-bold tabular-nums"
                      />
                      {mixedPayments.length > 2 && (
                        <button
                          type="button"
                          aria-label="Eliminar línea de pago"
                          onClick={() => setMixedPayments(mixedPayments.filter((x) => x.id !== mp.id))}
                          className="p-1 text-slate-400 hover:text-red-600"
                        >
                          <Trash2 className="w-3.5 h-3.5" aria-hidden="true" />
                        </button>
                      )}
                    </div>
                  ))}
                  <div className="flex items-center justify-between text-[11px] pt-1 border-t border-[var(--surface-border)]">
                    <button
                      type="button"
                      onClick={() =>
                        setMixedPayments([
                          ...mixedPayments,
                          {
                            id: `mp-${Date.now()}-${Math.random().toString(36).slice(2, 6)}`,
                            paymentMethod: 'CARD_POS',
                            amount: '',
                            referenceCode: '',
                          },
                        ])
                      }
                      className="text-brand-700 dark:text-brand-300 font-bold hover:underline"
                    >
                      + Agregar otro medio
                    </button>
                    <span
                      className={`font-mono font-bold tabular-nums ${
                        Math.abs(mixedRemaining) < 0.01
                          ? 'text-emerald-700 dark:text-emerald-400'
                          : 'text-red-700 dark:text-red-400'
                      }`}
                    >
                      {Math.abs(mixedRemaining) < 0.01
                        ? 'Cuadrado ✓'
                        : mixedRemaining > 0
                          ? `Falta ${formatPEN(mixedRemaining)}`
                          : `Excede ${formatPEN(Math.abs(mixedRemaining))}`}
                    </span>
                  </div>
                </div>
              )}

              {/* Tarjeta Total Sobria y Prominente (estilo referencia) */}
              <div className="bg-[var(--surface-tint)]/75 dark:bg-slate-900/80 border border-[var(--surface-border)] rounded-xl px-3.5 py-2.5 flex items-center justify-between">
                <div>
                  <span className="text-xs font-bold text-slate-800 dark:text-slate-200 block">
                    Total a cobrar
                  </span>
                  <span className="text-[10px] text-slate-500">
                    Gravado / Exonerado / IGV calculado por backend
                  </span>
                </div>
                <div className="text-2xl font-extrabold tracking-tight text-brand-600 dark:text-brand-400 font-mono tabular-nums">
                  {formatPEN(cartTotal)}
                </div>
              </div>

              {!canSell && (
                <div className="p-2 rounded-lg bg-amber-50 dark:bg-amber-950/70 border border-amber-300 dark:border-amber-800 text-xs text-amber-900 dark:text-amber-200 font-semibold">
                  Modo Preventa: su rol solo permite generar pedidos [F8]. El cobro en caja está restringido.
                </div>
              )}

              {canSell && !hasOpenCashSession && (
                <div className="p-2 rounded-lg bg-red-50 dark:bg-red-950/70 border border-red-200 dark:border-red-800 flex items-center justify-between gap-2 text-xs text-red-800 dark:text-red-200">
                  <span className="font-semibold">Caja cerrada: abra un turno para cobrar.</span>
                  <button
                    type="button"
                    onClick={() => openModule('customers')}
                    className="px-2.5 py-1 rounded bg-red-700 hover:bg-red-800 text-white font-bold shrink-0"
                  >
                    Abrir Turno
                  </button>
                </div>
              )}

              <div className="flex items-center justify-between text-[11px] text-slate-600 dark:text-slate-400">
                <label className="inline-flex items-center gap-1.5 cursor-pointer select-none">
                  <input
                    type="checkbox"
                    checked={autoPrintTicket}
                    onChange={(e) => setAutoPrintTicket(e.target.checked)}
                    className="rounded border-slate-300 text-brand-600 focus:ring-brand-500"
                  />
                  <Printer className="w-3.5 h-3.5 text-slate-500" />
                  <span>Auto-ticket 80mm al cobrar</span>
                </label>
                {recentSales.length > 0 && (
                  <button
                    type="button"
                    onClick={() => setTicketSaleId(recentSales[0].id)}
                    className="text-brand-600 dark:text-brand-400 hover:underline font-semibold"
                  >
                    Último ticket ({recentSales[0].full_document})
                  </button>
                )}
              </div>

              <div className="grid grid-cols-12 gap-2">
                <button
                  type="button"
                  onClick={handleCreateOrder}
                  className="col-span-4 py-2.5 px-3 rounded-lg bg-white hover:bg-[var(--surface-tint)] dark:bg-slate-900 dark:hover:bg-slate-700 text-slate-800 dark:text-slate-100 border border-[var(--surface-border)] font-semibold text-xs transition-colors"
                >
                  Preventa [F8]
                </button>
                <button
                  type="button"
                  disabled={!canSell || !hasOpenCashSession || submittingCheckout}
                  onClick={() => handleCheckoutSale()}
                  className={`col-span-8 py-2.5 px-3 rounded-lg font-bold text-sm shadow-sm transition-colors tabular-nums ${
                    canSell && hasOpenCashSession && !submittingCheckout
                      ? 'bg-brand-600 hover:bg-brand-700 text-white'
                      : 'bg-slate-200 text-slate-500 dark:bg-slate-700 dark:text-slate-400 cursor-not-allowed'
                  }`}
                >
                  {submittingCheckout ? 'Procesando cobro...' : `Cobrar ${formatPEN(cartTotal)} [F12]`}
                </button>
              </div>
            </div>
          </div>
        </div>
      </div>

      {/* MODAL OBLIGATORIO DE PSICOTROPICOS (DIGEMID) */}
      <PosPsychotropicModal
        open={psychoModalOpen}
        pendingItem={psychoPendingItem}
        doctors={masters.doctors || []}
        doctorId={psychoDoctorId}
        onDoctorIdChange={setPsychoDoctorId}
        prescriptionCode={psychoPrescriptionCode}
        onPrescriptionCodeChange={setPsychoPrescriptionCode}
        patientDoc={psychoPatientDoc}
        onPatientDocChange={setPsychoPatientDoc}
        patientName={psychoPatientName}
        onPatientNameChange={setPsychoPatientName}
        onClose={() => {
          setPsychoModalOpen(false);
          setPsychoPendingItem(null);
          focusSearchInput();
        }}
        onSubmit={handleConfirmPsychotropicModal}
      />

      {/* MODAL F6: HISTORIAL DE COMPRAS DEL CLIENTE */}
      <PosCustomerHistoryModal
        open={historyModalOpen}
        history={customerHistory}
        onClose={() => {
          setHistoryModalOpen(false);
          focusSearchInput();
        }}
      />

      {/* MODAL DE CONFIRMACION DESTRUCTIVA: NOTA DE CREDITO CON MOTIVO Y PIN SUPERVISOR */}
      <PosCreditNoteModal
        sale={ncModalSale}
        reasonCode={ncReasonCode}
        onReasonCodeChange={setNcReasonCode}
        reasonText={ncReasonText}
        onReasonTextChange={setNcReasonText}
        supervisorUsername={ncSupervisorUsername}
        onSupervisorUsernameChange={setNcSupervisorUsername}
        supervisorPin={ncSupervisorPin}
        onSupervisorPinChange={setNcSupervisorPin}
        onClose={() => setNcModalSale(null)}
        onSubmit={handleConfirmCreditNote}
      />

      {/* MODAL PIN SUPERVISOR POR DESCUENTO EXCESIVO */}
      <PosDiscountPinModal
        open={discountPinModalOpen}
        supervisorUsername={discountSupervisorUsername}
        onSupervisorUsernameChange={setDiscountSupervisorUsername}
        pin={discountSupervisorPin}
        onPinChange={setDiscountSupervisorPin}
        onClose={() => setDiscountPinModalOpen(false)}
        onSubmit={(e) => {
          e.preventDefault();
          handleCheckoutSale(discountSupervisorPin);
        }}
      />

      {/* MODAL DE TICKET TERMICO 80 MM */}
      <ThermalTicket80mmModal
        saleId={ticketSaleId}
        onClose={() => {
          setTicketSaleId(null);
          focusSearchInput();
        }}
      />
    </div>
  );
}
