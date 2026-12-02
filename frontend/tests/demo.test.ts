import { test } from 'node:test';
import assert from 'node:assert/strict';

const saved=new Map<string,string>();
Object.defineProperty(globalThis,'localStorage',{value:{getItem:(key:string)=>saved.get(key)??null,setItem:(key:string,value:string)=>saved.set(key,value)}});
Object.defineProperty(globalThis,'window',{value:new EventTarget()});
const {demoApi,resetDemo}=await import('../src/demo');
let now=Date.now();Date.now=()=>now;
const portfolio=()=>demoApi<any>('/accounts/browser-demo/portfolio');
const submit=(key:string,side='BUY',quantity=1)=>demoApi<any>('/accounts/browser-demo/orders','POST',{symbol:'AAPL',side,quantity},key);

test('sample trades reconcile cash, positions and ledger',async()=>{
  resetDemo();const p=await portfolio();
  assert.equal(p.account.cash,97200);
  assert.equal(p.positions.reduce((n:number,h:any)=>n+h.market_value,0),2800);
  assert.equal((await demoApi<any>('/accounts/browser-demo/ledger')).total,4);
});
test('duplicate submissions settle once and conflicting keys fail',async()=>{
  resetDemo();const first=await submit('same');assert.equal((await submit('same')).id,first.id);
  await assert.rejects(submit('same','BUY',2),/conflicts/);
  now+=1500;const p=await portfolio();assert.equal(p.account.cash,97000);assert.equal(p.account.reserved_cash,0);
  assert.equal((await demoApi<any>('/accounts/browser-demo/trades')).total,4);
});
test('cancellation releases reserved cash and survives later refreshes',async()=>{
  resetDemo();const o=await submit('cancel');now+=400;assert.equal((await portfolio()).account.reserved_cash,200);
  await demoApi('/orders/'+o.id+'/cancel','POST');now+=2000;
  const p=await portfolio();assert.equal(p.account.cash,97200);assert.equal(p.account.reserved_cash,0);
});
test('concurrent requests cannot overspend or oversell',async()=>{
  resetDemo();await submit('large-1','BUY',400);await submit('large-2','BUY',400);now+=1500;
  const p=await portfolio();assert.equal(p.account.cash,17200);assert.equal(p.account.reserved_cash,0);
  const orders=await demoApi<any>('/accounts/browser-demo/orders');assert.equal(orders.items[0].status,'REJECTED');
  resetDemo();await submit('sell-1','SELL',8);await submit('sell-2','SELL',8);now+=1500;
  const q=await portfolio();assert.equal(q.account.cash,98800);assert.equal(q.positions.find((h:any)=>h.symbol==='AAPL').quantity,0);
});
test('demo adapter rejects invalid quantities and unrelated account routes',async()=>{
  resetDemo();await assert.rejects(submit('bad','BUY',-1),/whole-share/);
  await assert.rejects(demoApi('/accounts/another-account/portfolio'),/full backend/);
});
