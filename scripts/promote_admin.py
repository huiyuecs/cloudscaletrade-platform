#!/usr/bin/env python3
"""Explicit local operator action. Does not store credentials or create a default admin."""
import subprocess
import sys
if len(sys.argv)!=2 or '@' not in sys.argv[1] or len(sys.argv[1])>254:
    raise SystemExit('Usage: python3 scripts/promote_admin.py registered-email')
email=sys.argv[1].lower().replace("'","''")
sql="UPDATE app_users SET role='ADMIN' WHERE email='"+email+"' RETURNING email;"
result=subprocess.run(['docker','compose','exec','-T','postgres','psql','-U','trade','-d','cloudscaletrade','-At','-c',sql],check=True,text=True,capture_output=True)
if 'UPDATE 1' not in result.stdout:raise SystemExit('Registered email not found')
print('Administrator role granted. Sign out and sign in again to issue a new role token.')
