import { Product } from '../../types/pharmacy';

export interface OfflineQueuedOp {
  id: string;
  endpoint: '/api/orders' | '/api/sales';
  method: 'POST';
  headers: Record<string, string>;
  body: any;
  summary: string;
  createdAt: string;
  retries: number;
  lastError?: string;
}

const QUEUE_KEY = 'sosfar_offline_queue_v1';
const CATALOG_CACHE_KEY_PREFIX = 'sosfar_catalog_cache_v1_wh_';

function getStorage(): Storage | null {
  try {
    return typeof window !== 'undefined' ? window.localStorage : null;
  } catch {
    return null;
  }
}

export function getOfflineQueue(): OfflineQueuedOp[] {
  const storage = getStorage();
  if (!storage) return [];
  try {
    const raw = storage.getItem(QUEUE_KEY);
    if (!raw) return [];
    const parsed = JSON.parse(raw);
    return Array.isArray(parsed) ? parsed : [];
  } catch {
    return [];
  }
}

function saveOfflineQueue(items: OfflineQueuedOp[]): void {
  const storage = getStorage();
  if (!storage) return;
  try {
    storage.setItem(QUEUE_KEY, JSON.stringify(items));
  } catch {
    // ignore quota error
  }
}

export function enqueueOfflineOperation(
  op: Omit<OfflineQueuedOp, 'createdAt' | 'retries'>,
): OfflineQueuedOp[] {
  const current = getOfflineQueue();
  if (current.some((item) => item.id === op.id)) {
    return current;
  }
  const next: OfflineQueuedOp[] = [
    ...current,
    {
      ...op,
      createdAt: new Date().toISOString(),
      retries: 0,
    },
  ];
  saveOfflineQueue(next);
  return next;
}

export function removeOfflineOperation(id: string): OfflineQueuedOp[] {
  const next = getOfflineQueue().filter((item) => item.id !== id);
  saveOfflineQueue(next);
  return next;
}

export async function flushOfflineQueue(
  fetchImpl: typeof fetch = fetch,
): Promise<{ synced: number; failed: number; remaining: number }> {
  const queue = getOfflineQueue();
  if (queue.length === 0) {
    return { synced: 0, failed: 0, remaining: 0 };
  }

  let synced = 0;
  let failed = 0;
  const remaining: OfflineQueuedOp[] = [];

  for (const op of queue) {
    try {
      const res = await fetchImpl(op.endpoint, {
        method: op.method,
        headers: op.headers,
        body: JSON.stringify(op.body),
      });
      if (res.ok || (res.status >= 400 && res.status < 500 && res.status !== 408 && res.status !== 429)) {
        // 2xx synced, or 4xx permanent domain rejection (do not infinite-retry)
        if (res.ok) synced++;
        else failed++;
      } else {
        failed++;
        remaining.push({ ...op, retries: op.retries + 1, lastError: `HTTP ${res.status}` });
      }
    } catch (err: any) {
      failed++;
      remaining.push({
        ...op,
        retries: op.retries + 1,
        lastError: err?.message || 'Sin conexión',
      });
    }
  }

  saveOfflineQueue(remaining);
  return { synced, failed, remaining: remaining.length };
}

export function saveCatalogSnapshot(warehouseId: number, products: Product[]): void {
  const storage = getStorage();
  if (!storage || !Array.isArray(products)) return;
  try {
    storage.setItem(`${CATALOG_CACHE_KEY_PREFIX}${warehouseId}`, JSON.stringify(products.slice(0, 500)));
  } catch {
    // ignore storage quota errors
  }
}

export function loadCatalogSnapshot(warehouseId: number): Product[] {
  const storage = getStorage();
  if (!storage) return [];
  try {
    const raw = storage.getItem(`${CATALOG_CACHE_KEY_PREFIX}${warehouseId}`);
    if (!raw) return [];
    const parsed = JSON.parse(raw);
    return Array.isArray(parsed) ? parsed : [];
  } catch {
    return [];
  }
}
