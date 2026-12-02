import { demoApi, demoMode } from './demo';
let csrf = '';
export async function refreshCsrf() {
  if (demoMode) return;
  const response = await fetch('/api/auth/csrf', { credentials: 'same-origin' });
  if (!response.ok) throw new Error('Unable to establish a secure connection');
  csrf = (await response.json()).token;
}
export async function api<T>(path: string, method = 'GET', data?: unknown, key?: string): Promise<T> {
  if (demoMode) return demoApi<T>(path, method, data, key);
  if (method !== 'GET' && !csrf) await refreshCsrf();
  const headers: Record<string,string> = { 'Content-Type': 'application/json' };
  if (method !== 'GET') {
    const cookie = document.cookie.split('; ').find(v => v.startsWith('XSRF-TOKEN='));
    headers['X-XSRF-TOKEN'] = cookie ? decodeURIComponent(cookie.substring(11)) : csrf;
  }
  if (key) headers['Idempotency-Key'] = key;
  const response = await fetch('/api' + path, { method, credentials: 'same-origin', headers, body: data === undefined ? undefined : JSON.stringify(data) });
  if (!response.ok) {
    let detail = response.status === 401 ? 'Your session has expired. Please sign in again.' : `Request failed (${response.status})`;
    try { const body = await response.json(); detail = body.detail || detail; } catch { /* Empty security response. */ }
    if (response.status === 401) window.dispatchEvent(new Event('session-expired'));
    throw new Error(detail);
  }
  return response.status === 204 ? undefined as T : response.json();
}
export type User = { id: string; email: string; display_name: string; role: string; account_id: string };
export type Order = { id: string; symbol: string; side: 'BUY'|'SELL'; quantity: number; status: string; created_at: string; rejection_reason?: string; failure_reason?: string; recovery_status?:string };
export type Position = { symbol: string; quantity: number; available_quantity: number; reserved_quantity:number; cost_basis: number; price: number; market_value: number; unrealized_pnl: number };
export type Portfolio = { account: { cash: number; reserved_cash: number; available_cash: number }; positions: Position[] };
export type Page<T> = { items: T[]; total: number; page: number; size: number };
export type Quote = { symbol:string; price:number };
export type Trade = { id:string; order_id:string; symbol:string; side:string; quantity:number; price:number; realized_pnl:number; created_at:string };
export type Ledger = { id:number; kind:string; cash_delta:number; balance_after:number; symbol?:string; quantity_delta:number; created_at:string };
export const money = (v:number) => new Intl.NumberFormat('en-US',{style:'currency',currency:'USD'}).format(v);
export const shortId = (id:string) => id.slice(0,8).toUpperCase();
export const isCancellable = (status:string) => ['SUBMITTED','VALIDATED'].includes(status);
