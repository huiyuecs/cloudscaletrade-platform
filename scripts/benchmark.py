#!/usr/bin/env python3
"""Repeatable HTTP acceptance + asynchronously observed settlement benchmark.
Creates an isolated funded paper account. No real exchange or money involved.
"""
import argparse
import concurrent.futures
import json
import math
import time
from client import Client
p=argparse.ArgumentParser()
p.add_argument('--orders',type=int,default=100)
p.add_argument('--concurrency',type=int,default=8)
a=p.parse_args()
if not 1<=a.orders<=400 or not 1<=a.concurrency<=32:
    p.error('orders must be 1–400 and concurrency 1–32')
client=Client();client.register()
path='/accounts/'+client.account+'/orders'
started=time.perf_counter()
def submit(index):
    begin=time.perf_counter()
    order=client.call(path,{'symbol':'AAPL','side':'BUY','quantity':1},key='bench-'+str(index))
    return order['id'],begin,(time.perf_counter()-begin)*1000
with concurrent.futures.ThreadPoolExecutor(max_workers=a.concurrency) as pool:
    submitted=list(pool.map(submit,range(a.orders)))
accepted=time.perf_counter()
remaining={row[0]:row[1] for row in submitted};latencies=[]
while remaining and time.perf_counter()-started<180:
    all_orders=[]
    for page in range(math.ceil(a.orders/100)):
        all_orders+=client.call(path+f'?size=100&page={page}')['items']
    now=time.perf_counter()
    for order in all_orders:
        if order['id'] in remaining and order['status']=='SETTLED':
            latencies.append((now-remaining.pop(order['id']))*1000)
        elif order['status'] in ('FAILED','REJECTED'):
            raise AssertionError(order)
    if remaining:time.sleep(.2)
assert not remaining,'Settlement timeout'
finished=time.perf_counter()
portfolio=client.call('/accounts/'+client.account+'/portfolio')
assert portfolio['account']['cash']==100000-a.orders*200
assert portfolio['account']['reserved_cash']==0
assert portfolio['positions'][0]['quantity']==a.orders
assert client.call('/accounts/'+client.account+'/ledger')['total']==a.orders+1

def percentiles(values):
    values=sorted(values)
    return {f'p{q}':round(values[max(0,math.ceil(q/100*len(values))-1)],2) for q in (50,95,99)}
print(json.dumps({'orders':a.orders,'concurrency':a.concurrency,'accepted_per_second':round(a.orders/(accepted-started),2),'settled_per_second':round(a.orders/(finished-started),2),'acceptance_latency_ms':percentiles([r[2] for r in submitted]),'observed_settlement_latency_ms':percentiles(latencies),'elapsed_seconds':round(finished-started,3),'cash_reconciled':True,'ledger_entries':a.orders+1,'scope':'single local account; settlement latency includes HTTP polling delay'},indent=2))
