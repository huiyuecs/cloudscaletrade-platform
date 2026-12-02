import type { Ledger, Order, Page, Portfolio, Quote, Trade, User } from './api';

// Presentation adapter only. The default build always uses the Spring Boot API.
// No passwords, remote requests, or claims of Kafka processing in this mode.
export const demoMode = import.meta.env?.VITE_DEMO === 'true';
const STORAGE = 'cloudscaletrade-browser-demo-v1';
const quotes: Quote[] = [{symbol:'AAPL',price:200},{symbol:'MSFT',price:400},{symbol:'NVDA',price:150}];
type DemoOrder = Order & { idempotency_key: string; execution_price?: number };
type Holding = { symbol: string; quantity: number; reserved_quantity: number; cost_basis: number };
type State = { cash: number; reserved: number; holdings: Holding[]; orders: DemoOrder[]; trades: Trade[]; ledger: Ledger[] };
const user: User = {id:'browser-demo',account_id:'browser-demo',email:'demo@example.test',display_name:'Demo Trader',role:'TRADER'};

function seed(): State {
  const state: State = {cash:100000,reserved:0,holdings:[],orders:[],trades:[],ledger:[{id:1,kind:'OPENING',cash_delta:100000,balance_after:100000,quantity_delta:0,created_at:new Date(Date.now()-1200000).toISOString()}]};
  for (const [index,spec] of [{symbol:'AAPL',side:'BUY',quantity:10},{symbol:'AAPL',side:'SELL',quantity:2},{symbol:'MSFT',side:'BUY',quantity:3}].entries()) {
    const order: DemoOrder = {...spec,side:spec.side as 'BUY'|'SELL',id:crypto.randomUUID(),idempotency_key:'sample-'+index,status:'EXECUTED',created_at:new Date(Date.now()-(3-index)*300000).toISOString(),execution_price:quotes.find(q=>q.symbol===spec.symbol)!.price};
    const total=order.quantity*order.execution_price!;
    if(order.side==='BUY') state.reserved+=total;
    else state.holdings.find(h=>h.symbol===order.symbol)!.reserved_quantity+=order.quantity;
    settle(state,order); state.orders.unshift(order);
  }
  return state;
}
function read(): State {
  try { const value=localStorage.getItem(STORAGE); if(value) return JSON.parse(value) as State; } catch { /* A disabled or cleared store starts a fresh demo. */ }
  return seed();
}
let state = read();
function save(){try{localStorage.setItem(STORAGE,JSON.stringify(state))}catch{/* Private browsing can still use the in-memory demo. */}}
export function resetDemo(){state=seed();save();window.dispatchEvent(new Event('demo-updated'))}

function settle(s: State,o: DemoOrder) {
  const price=o.execution_price!,total=price*o.quantity;
  let holding=s.holdings.find(h=>h.symbol===o.symbol);
  if(!holding){holding={symbol:o.symbol,quantity:0,reserved_quantity:0,cost_basis:0};s.holdings.push(holding)}
  let realized=0;
  if(o.side==='BUY'){s.cash-=total;s.reserved-=total;holding.quantity+=o.quantity;holding.cost_basis+=total}
  else {const released=holding.cost_basis*o.quantity/holding.quantity;realized=total-released;holding.cost_basis-=released;holding.quantity-=o.quantity;holding.reserved_quantity-=o.quantity;s.cash+=total}
  o.status='SETTLED';
  s.trades.unshift({id:crypto.randomUUID(),order_id:o.id,symbol:o.symbol,side:o.side,quantity:o.quantity,price,realized_pnl:realized,created_at:o.created_at});
  s.ledger.unshift({id:s.ledger.length+1,kind:'TRADE',cash_delta:o.side==='BUY'?-total:total,balance_after:s.cash,symbol:o.symbol,quantity_delta:o.side==='BUY'?o.quantity:-o.quantity,created_at:o.created_at});
}
function advance(){
  for(const o of [...state.orders].reverse()){
    const age=Date.now()-Date.parse(o.created_at);
    if(o.status==='SUBMITTED'&&age>=300){
      const quote=quotes.find(q=>q.symbol===o.symbol),holding=state.holdings.find(h=>h.symbol===o.symbol);
      if(!quote||(o.side==='BUY'?state.cash-state.reserved<quote.price*o.quantity:!holding||holding.quantity-holding.reserved_quantity<o.quantity)){
        o.status='REJECTED';o.rejection_reason=!quote?'Unsupported symbol':o.side==='BUY'?'Insufficient available cash':'Insufficient available shares';continue;
      }
      o.execution_price=quote.price;o.status='VALIDATED';
      if(o.side==='BUY')state.reserved+=quote.price*o.quantity;else holding!.reserved_quantity+=o.quantity;
    }
    if(o.status==='VALIDATED'&&age>=900)o.status='EXECUTED';
    if(o.status==='EXECUTED'&&age>=1400)settle(state,o);
  }
  save();
}
function page<T>(items:T[],url:URL):Page<T>{const n=Math.max(0,Number(url.searchParams.get('page')||0)),size=Math.max(1,Number(url.searchParams.get('size')||10));return {items:items.slice(n*size,(n+1)*size),total:items.length,page:n,size}}

export async function demoApi<T>(path:string,method='GET',data?:unknown,key?:string):Promise<T>{
  advance();
  const url=new URL(path,'https://browser-demo.invalid'),p=url.pathname;
  let result:unknown;
  if(p==='/auth/me'||p==='/auth/demo')result=user;
  else if(p==='/auth/logout')result=undefined;
  else if(p==='/quotes')result=quotes;
  else if(p==='/accounts/browser-demo/portfolio')result={account:{cash:state.cash,reserved_cash:state.reserved,available_cash:state.cash-state.reserved},positions:state.holdings.map(h=>({...h,available_quantity:h.quantity-h.reserved_quantity,price:quotes.find(q=>q.symbol===h.symbol)!.price,market_value:h.quantity*quotes.find(q=>q.symbol===h.symbol)!.price,unrealized_pnl:h.quantity*quotes.find(q=>q.symbol===h.symbol)!.price-h.cost_basis}))} satisfies Portfolio;
  else if(p==='/accounts/browser-demo/orders'&&method==='POST'){
    const request=data as {symbol:string;side:'BUY'|'SELL';quantity:number};
    if(!key)throw new Error('An idempotency key is required');
    const existing=state.orders.find(o=>o.idempotency_key===key);
    if(existing){if(existing.symbol!==request.symbol||existing.side!==request.side||existing.quantity!==request.quantity)throw new Error('Idempotency key conflicts with an earlier order');result=existing}
    else{
      if(!['BUY','SELL'].includes(request.side)||!Number.isInteger(request.quantity)||request.quantity<1||request.quantity>1000000)throw new Error('Enter a valid side and whole-share quantity');
      const order:DemoOrder={...request,id:crypto.randomUUID(),idempotency_key:key,status:'SUBMITTED',created_at:new Date(Date.now()).toISOString()};state.orders.unshift(order);save();result=order;
    }
  }
  else if(p==='/accounts/browser-demo/orders')result=page(state.orders,url);
  else if(p==='/accounts/browser-demo/trades')result=page(state.trades,url);
  else if(p==='/accounts/browser-demo/ledger')result=page(state.ledger,url);
  else if(/^\/orders\/[^/]+\/cancel$/.test(p)&&method==='POST'){
    const o=state.orders.find(o=>o.id===p.split('/')[2]);
    if(!o||!['SUBMITTED','VALIDATED'].includes(o.status))throw new Error('This order can no longer be cancelled');
    if(o.status==='VALIDATED'){if(o.side==='BUY')state.reserved-=o.quantity*o.execution_price!;else state.holdings.find(h=>h.symbol===o.symbol)!.reserved_quantity-=o.quantity}
    o.status='CANCELLED';save();result=o;
  }
  else throw new Error('This operation is available in the full backend only');
  return structuredClone(result) as T;
}
