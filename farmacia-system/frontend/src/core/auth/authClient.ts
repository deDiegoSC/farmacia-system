export interface AuthUser {
  id: number;
  username: string;
  fullName: string;
  dni?: string | null;
  branchId: number;
  roles: string[];
  permissions: string[];
}

export interface StoredAuthSession {
  accessToken: string;
  refreshToken: string;
  user: AuthUser;
}

const AUTH_STORAGE_KEY = 'sosfar_auth_session_v1';

let interceptorInstalled = false;
let refreshInFlight: Promise<StoredAuthSession | null> | null = null;

export function getStoredAuth(): StoredAuthSession | null {
  try {
    const raw = localStorage.getItem(AUTH_STORAGE_KEY);
    if (!raw) return null;
    const parsed = JSON.parse(raw);
    if (!parsed?.accessToken || !parsed?.refreshToken || !parsed?.user) return null;
    return parsed as StoredAuthSession;
  } catch {
    return null;
  }
}

export function setStoredAuth(session: StoredAuthSession): void {
  localStorage.setItem(AUTH_STORAGE_KEY, JSON.stringify(session));
}

export function clearStoredAuth(): void {
  localStorage.removeItem(AUTH_STORAGE_KEY);
}

async function performRefreshToken(
  nativeFetch: typeof window.fetch,
): Promise<StoredAuthSession | null> {
  const current = getStoredAuth();
  if (!current?.refreshToken) return null;

  try {
    const res = await nativeFetch('/api/auth/refresh', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ refreshToken: current.refreshToken }),
    });
    if (!res.ok) {
      clearStoredAuth();
      return null;
    }
    const data = await res.json();
    const nextSession: StoredAuthSession = {
      accessToken: data.accessToken,
      refreshToken: data.refreshToken,
      user: data.user,
    };
    setStoredAuth(nextSession);
    return nextSession;
  } catch {
    return null;
  }
}

/**
 * Interceptor global idempotente para window.fetch:
 * - Inyecta Authorization: Bearer <accessToken> en peticiones /api/*
 * - Ante HTTP 401 refresca una sola vez con refreshToken compartido y reintenta
 */
export function installAuthFetchInterceptor(): void {
  if (interceptorInstalled || typeof window === 'undefined') return;
  interceptorInstalled = true;

  const nativeFetch = window.fetch.bind(window);

  window.fetch = async (input: RequestInfo | URL, init?: RequestInit): Promise<Response> => {
    const urlStr = typeof input === 'string' ? input : input instanceof Request ? input.url : input.toString();
    const isApiCall = urlStr.startsWith('/api/') || urlStr.includes('://localhost:8080/api/');
    const isPublicAuthCall =
      urlStr.includes('/api/auth/login') ||
      urlStr.includes('/api/auth/refresh') ||
      urlStr.includes('/api/auth/logout') ||
      urlStr.includes('/api/auth/demo-accounts');

    if (!isApiCall || isPublicAuthCall) {
      return nativeFetch(input, init);
    }

    const session = getStoredAuth();
    const headers = new Headers(
      init?.headers || (input instanceof Request ? input.headers : undefined),
    );
    if (session?.accessToken && !headers.has('Authorization')) {
      headers.set('Authorization', `Bearer ${session.accessToken}`);
    }

    const firstRes = await nativeFetch(input, { ...init, headers });
    if (firstRes.status !== 401 || !session?.refreshToken) {
      return firstRes;
    }

    if (!refreshInFlight) {
      refreshInFlight = performRefreshToken(nativeFetch).finally(() => {
        refreshInFlight = null;
      });
    }
    const refreshed = await refreshInFlight;
    if (!refreshed) {
      clearStoredAuth();
      window.dispatchEvent(new Event('sosfar:auth-expired'));
      return firstRes;
    }

    const retryHeaders = new Headers(
      init?.headers || (input instanceof Request ? input.headers : undefined),
    );
    retryHeaders.set('Authorization', `Bearer ${refreshed.accessToken}`);
    return nativeFetch(input, { ...init, headers: retryHeaders });
  };
}
