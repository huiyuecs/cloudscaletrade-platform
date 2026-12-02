#!/usr/bin/env python3
"""Audited recovery, replacing unsafe direct broker republishing.
CST_EMAIL / CST_PASSWORD must belong to an administrator.
Usage: python3 scripts/replay_dlt.py ORDER_UUID 'Investigation and repair reason'
"""
import json
import sys
import uuid
from client import Client
if len(sys.argv) != 3:
    raise SystemExit("Usage: python3 scripts/replay_dlt.py ORDER_UUID 'Repair reason'")
identifier = str(uuid.UUID(sys.argv[1]))
client = Client()
client.login()
print(json.dumps(client.call('/admin/orders/' + identifier + '/recover', {'action':'REPLAY','reason':sys.argv[2]}),indent=2))
