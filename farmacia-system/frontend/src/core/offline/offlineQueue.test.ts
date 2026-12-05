import { beforeEach, describe, expect, it, vi } from 'vitest';
import {
  enqueueOfflineOperation,
  flushOfflineQueue,
  getOfflineQueue,
  loadCatalogSnapshot,
  saveCatalogSnapshot,
} from './offlineQueue';

describe('offlineQueue & catalog snapshot', () => {
  beforeEach(() => {
    window.localStorage.clear();
  });

  it('deduplicates queued operations by id and flushes cleanly when server responds ok', async () => {
    enqueueOfflineOperation({
      id: 'idem-001',
      endpoint: '/api/sales',
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'Idempotency-Key': 'idem-001' },
      body: { total: 25.0 },
      summary: 'BOLETA S/ 25.00',
    });
    enqueueOfflineOperation({
      id: 'idem-001',
      endpoint: '/api/sales',
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'Idempotency-Key': 'idem-001' },
      body: { total: 25.0 },
      summary: 'BOLETA S/ 25.00',
    });
    expect(getOfflineQueue()).toHaveLength(1);

    const mockFetch = vi.fn().mockResolvedValue(new Response('{}', { status: 200 }));
    const res = await flushOfflineQueue(mockFetch as unknown as typeof fetch);
    expect(res).toEqual({ synced: 1, failed: 0, remaining: 0 });
    expect(getOfflineQueue()).toHaveLength(0);
  });

  it('retains operation in queue if network error persists', async () => {
    enqueueOfflineOperation({
      id: 'ord-002',
      endpoint: '/api/orders',
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: { items: [] },
      summary: 'Preventa offline',
    });

    const failingFetch = vi.fn().mockRejectedValue(new TypeError('Failed to fetch'));
    const res = await flushOfflineQueue(failingFetch as unknown as typeof fetch);
    expect(res).toEqual({ synced: 0, failed: 1, remaining: 1 });
    expect(getOfflineQueue()[0].retries).toBe(1);
  });

  it('stores and loads warehouse catalog snapshots', () => {
    saveCatalogSnapshot(1, [{ id: 1, sku: 'MED-1', name: 'Paracetamol' } as any]);
    const loaded = loadCatalogSnapshot(1);
    expect(loaded).toHaveLength(1);
    expect(loaded[0].sku).toBe('MED-1');
  });
});
