#!/usr/bin/env python3
import json
import time
from urllib.error import HTTPError
from client import Client

client = Client()
client.register()
path = '/accounts/' + client.account + '/orders'
request = {'symbol': 'AAPL', 'side': 'BUY', 'quantity': 1}
def settled(identifier):
    for _ in range(120):
        order = client.call('/orders/' + identifier)
        if order['status'] in ('SETTLED', 'REJECTED', 'FAILED'):
            assert order['status'] == 'SETTLED', order
            return
        time.sleep(.5)
    raise AssertionError('Settlement timeout')

first = client.call(path, request, key='smoke-buy')
assert client.call(path, request, key='smoke-buy')['id'] == first['id']
settled(first['id'])
try:
    client.call(path, dict(request, quantity=2), key='smoke-buy')
    raise AssertionError('Expected idempotency conflict')
except HTTPError as error:
    assert error.code == 409
sell = client.call(path, dict(request, side='SELL'), key='smoke-sell')
settled(sell['id'])
bad = client.call(path, dict(request, symbol='UNKNOWN'), key='smoke-bad')
for _ in range(120):
    order = client.call('/orders/' + bad['id'])
    if order['status'] == 'REJECTED': break
    time.sleep(.5)
else: raise AssertionError('Rejection timeout')
portfolio = client.call('/accounts/' + client.account + '/portfolio')
assert portfolio['account']['cash'] == 100000
assert portfolio['account']['reserved_cash'] == 0
assert client.call('/accounts/' + client.account + '/trades')['total'] == 2
assert client.call('/accounts/' + client.account + '/ledger')['total'] == 3
print(json.dumps({'result':'PASS','account':client.account,'buy':first['id'],'sell':sell['id'],'cash':portfolio['account']['cash']},indent=2))
