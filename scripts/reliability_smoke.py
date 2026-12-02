#!/usr/bin/env python3
"""Temporarily stops/restores this project's dependencies; use only on a local demo stack."""
import json
import subprocess
import time
from client import Client
client = Client()
client.register()
def compose(*args):
    subprocess.run(['docker', 'compose', *args], check=True, timeout=150, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
def settled(identifier):
    for _ in range(240):
        order = client.call('/orders/' + identifier)
        if order['status'] == 'SETTLED': return
        if order['status'] in ('FAILED','REJECTED'): raise AssertionError(order)
        time.sleep(.5)
    raise AssertionError('Recovery timeout')
results = {}
try:
    compose('stop', 'redis')
    assert client.call('/quotes/MSFT')['source'] == 'database'
    results['redis_database_fallback'] = 'PASS'
finally:
    compose('up', '-d', '--wait', 'redis')
path = '/accounts/' + client.account + '/orders'
request = {'symbol':'AAPL','side':'BUY','quantity':1}
try:
    compose('stop', 'kafka')
    order = client.call(path, request, key='outage-buy')
    assert client.call('/orders/' + order['id'])['status'] == 'SUBMITTED'
    results['kafka_down_durable_acceptance'] = 'PASS'
finally:
    compose('up', '-d', '--wait', 'kafka')
settled(order['id'])
assert client.call(path, request, key='outage-buy')['id'] == order['id']
settled(client.call(path, dict(request,side='SELL'), key='outage-sell')['id'])
results['recovery_settlement_and_deduplication'] = 'PASS'
print(json.dumps(results,indent=2))
