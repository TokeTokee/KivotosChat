"""Run interactively on the server, never send these credentials to chat."""
import getpass
import json
import os
import secrets

path = '/etc/kivotos/config.json'
if os.path.exists(path):
    raise SystemExit('Configuration already exists; edit it deliberately rather than replacing the token.')
key = getpass.getpass('DeepSeek API Key: ').strip()
model = input('DeepSeek model (same model name as your working app): ').strip()
ntfy = getpass.getpass('ntfy access token for feng: ').strip()
if not key or not model or not ntfy:
    raise SystemExit('All fields are required.')
token = secrets.token_urlsafe(32)
fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
with os.fdopen(fd, 'w', encoding='utf-8') as f:
    json.dump(dict(DEEPSEEK_API_KEY=key, DEEPSEEK_MODEL=model, NTFY_TOKEN=ntfy,
                   KIVOTOS_TOKEN=token), f)
print('Paste this server access token into KivotosChat (keep it private):')
print(token)
