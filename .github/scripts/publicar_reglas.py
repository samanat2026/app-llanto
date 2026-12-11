"""Publica las reglas de Firestore con la API de Firebase Rules.
1) Crea un conjunto de reglas (Firebase lo revisa; si tiene errores, falla aquí y no se publica nada).
2) Lo pone como las reglas activas de Firestore."""
import json, os, sys
import requests
from google.oauth2 import service_account
from google.auth.transport.requests import Request

sa = json.loads(os.environ['FIREBASE_SA'])
project = sa['project_id']
cred = service_account.Credentials.from_service_account_info(
    sa, scopes=['https://www.googleapis.com/auth/cloud-platform'])
cred.refresh(Request())
H = {'Authorization': f'Bearer {cred.token}', 'Content-Type': 'application/json'}
API = f'https://firebaserules.googleapis.com/v1/projects/{project}'

src = open(sys.argv[1], encoding='utf-8').read()
r = requests.post(f'{API}/rulesets', headers=H, json={
    'source': {'files': [{'name': 'firestore.rules', 'content': src}]}})
if not r.ok:
    print('::error::Firebase rechazó las reglas (no se publicó nada)')
    print(r.text); sys.exit(1)
ruleset = r.json()['name']
print('Reglas revisadas sin errores:', ruleset)

release = f'projects/{project}/releases/cloud.firestore'
r = requests.patch(f'https://firebaserules.googleapis.com/v1/{release}', headers=H,
                   json={'release': {'name': release, 'rulesetName': ruleset}})
if r.status_code == 404:
    r = requests.post(f'{API}/releases', headers=H, json={'name': release, 'rulesetName': ruleset})
if not r.ok:
    print('::error::No pude activar las reglas'); print(r.text); sys.exit(1)
print('✅ Reglas publicadas en', project)
