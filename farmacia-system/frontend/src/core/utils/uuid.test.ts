import { describe, expect, it } from 'vitest';
import { generateIdempotencyKey, parseJsonSafe } from './uuid';

describe('uuid & parseJsonSafe', () => {
  it('generates unique UUID v4 formatted idempotency keys', () => {
    const k1 = generateIdempotencyKey();
    const k2 = generateIdempotencyKey();
    expect(k1).not.toEqual(k2);
    expect(k1).toMatch(/^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i);
  });

  it('parses valid JSON responses and returns fallback object on empty or HTML errors', async () => {
    const okRes = new Response(JSON.stringify({ id: 42, status: 'OK' }), { status: 200 });
    expect(await parseJsonSafe(okRes)).toEqual({ id: 42, status: 'OK' });

    const htmlErrRes = new Response('<html>502 Bad Gateway</html>', { status: 502 });
    expect(await parseJsonSafe(htmlErrRes)).toBeNull();

    const emptyRes = new Response('', { status: 204 });
    expect(await parseJsonSafe(emptyRes)).toBeNull();
  });
});
