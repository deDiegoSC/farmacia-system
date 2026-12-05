import { parseJsonSafe } from './uuid';

export interface DniLookupResult {
  documentType: string;
  documentNumber: string;
  fullName: string;
  firstNames?: string;
  paternalSurname?: string;
  maternalSurname?: string;
  source?: string;
}

export interface RucLookupResult {
  documentType: string;
  documentNumber: string;
  businessName: string;
  address?: string;
  status?: string;
  condition?: string;
  ubigeo?: string;
  department?: string;
  province?: string;
  district?: string;
  source?: string;
}

export async function lookupDni(dni: string): Promise<DniLookupResult> {
  const clean = dni.trim();
  const res = await fetch(`/api/v1/lookup/dni/${encodeURIComponent(clean)}`);
  const data = await parseJsonSafe(res);
  if (!res.ok) {
    throw new Error(data.message || 'No se pudo consultar el DNI en RENIEC.');
  }
  return data as DniLookupResult;
}

export async function lookupRuc(ruc: string): Promise<RucLookupResult> {
  const clean = ruc.trim();
  const res = await fetch(`/api/v1/lookup/ruc/${encodeURIComponent(clean)}`);
  const data = await parseJsonSafe(res);
  if (!res.ok) {
    throw new Error(data.message || 'No se pudo consultar el RUC en SUNAT.');
  }
  return data as RucLookupResult;
}

export function suggestUsernameFromFullName(fullName: string): string {
  const normalized = fullName
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .toLowerCase()
    .replace(/[^a-z0-9\s]/g, ' ')
    .trim();
  if (!normalized) return '';
  const parts = normalized.split(/\s+/).filter(Boolean);
  if (parts.length === 1) return parts[0].slice(0, 20);
  return `${parts[0][0]}${parts[1]}`.slice(0, 20);
}
