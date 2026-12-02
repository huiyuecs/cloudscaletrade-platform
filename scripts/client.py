"""Cookie + CSRF API client shared by reproducible project scripts."""
import http.cookiejar
import json
import os
import secrets
import uuid
from urllib.parse import unquote
import threading
from urllib.request import Request, build_opener, HTTPCookieProcessor
from urllib.error import HTTPError

class Client:
    def __init__(self):
        self.base = os.environ.get('API_URL', 'http://localhost:8080')
        self.cookies = http.cookiejar.CookieJar()
        self.opener = build_opener(HTTPCookieProcessor(self.cookies))
        self.prepare_lock = threading.Lock()
        self.csrf = self.call('/auth/csrf')['token']
        self.user = None

    def call(self, path, data=None, method=None, key=None):
        method = method or ('POST' if data is not None else 'GET')
        headers = {'Content-Type': 'application/json'}
        with self.prepare_lock:
            pairs = [(cookie.name, cookie.value) for cookie in self.cookies]
            headers['Cookie'] = '; '.join(name + '=' + value for name, value in pairs)
            if method != 'GET':
                headers['X-XSRF-TOKEN'] = unquote(next((value for name, value in pairs if name == 'XSRF-TOKEN'), self.csrf))
        if key:
            headers['Idempotency-Key'] = key
        request = Request(self.base + '/api' + path, method=method, headers=headers,
                          data=json.dumps(data).encode() if data is not None else None)
        with self.opener.open(request, timeout=20) as response:
            return json.load(response) if response.status != 204 else None

    def register(self):
        self.user = self.call('/auth/register', {
            'email': 'script-' + str(uuid.uuid4()) + '@example.test',
            'name': 'Verification Trader', 'password': secrets.token_urlsafe(24)})
        self.account = self.user['account_id']
        return self.user

    def login(self):
        email, password = os.environ.get('CST_EMAIL'), os.environ.get('CST_PASSWORD')
        if not email or not password:
            raise SystemExit('Set CST_EMAIL and CST_PASSWORD in your environment; credentials are never printed.')
        self.user = self.call('/auth/login', {'email': email, 'password': password})
        self.account = self.user['account_id']
        return self.user
