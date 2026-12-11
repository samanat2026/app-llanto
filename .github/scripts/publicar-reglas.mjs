// Publica firestore.rules con la API de Firebase Rules (sin instalar nada).
// Usa la cuenta de servicio del secreto FIREBASE_SA. Los errores salen como anotaciones de GitHub.
import { readFileSync } from 'node:fs';
import { createSign } from 'node:crypto';

const PROJECT = 'app-llanto';
const fail = (msg) => { console.log(`::error::${msg.replace(/\n/g, ' ').slice(0, 900)}`); process.exit(1); };

let sa;
try { sa = JSON.parse(process.env.SA || ''); } catch { fail('El secreto FIREBASE_SA no es un JSON válido: pega TODO el archivo de la cuenta de servicio.'); }
if (!sa.client_email || !sa.private_key) fail('Al secreto FIREBASE_SA le falta client_email o private_key.');

// Token de acceso (JWT firmado con la llave de la cuenta de servicio)
const b64 = o => Buffer.from(typeof o === 'string' ? o : JSON.stringify(o)).toString('base64url');
const now = Math.floor(Date.now() / 1000);
const head = b64({ alg: 'RS256', typ: 'JWT' });
const claim = b64({ iss: sa.client_email, scope: 'https://www.googleapis.com/auth/firebase https://www.googleapis.com/auth/cloud-platform', aud: 'https://oauth2.googleapis.com/token', iat: now, exp: now + 3600 });
const sig = createSign('RSA-SHA256').update(`${head}.${claim}`).sign(sa.private_key, 'base64url');
const tr = await fetch('https://oauth2.googleapis.com/token', { method: 'POST', headers: { 'content-type': 'application/x-www-form-urlencoded' },
  body: new URLSearchParams({ grant_type: 'urn:ietf:params:oauth:grant-type:jwt-bearer', assertion: `${head}.${claim}.${sig}` }) });
const tj = await tr.json();
if (!tj.access_token) fail(`No pude iniciar sesión con la cuenta de servicio: ${JSON.stringify(tj)}`);
const H = { authorization: `Bearer ${tj.access_token}`, 'content-type': 'application/json' };
const API = `https://firebaserules.googleapis.com/v1/projects/${PROJECT}`;

// 1. Crear el conjunto de reglas (Firebase también revisa que estén bien escritas)
const rules = readFileSync('firestore.rules', 'utf8');
const rr = await fetch(`${API}/rulesets`, { method: 'POST', headers: H, body: JSON.stringify({ source: { files: [{ name: 'firestore.rules', content: rules }] } }) });
const rs = await rr.json();
if (!rr.ok) fail(`Firebase rechazó las reglas (${rr.status}): ${JSON.stringify(rs.error || rs)}`);
console.log('Reglas creadas:', rs.name);

// 2. Ponerlas en uso para Firestore
const rel = `projects/${PROJECT}/releases/cloud.firestore`;
const up = await fetch(`https://firebaserules.googleapis.com/v1/${rel}`, { method: 'PATCH', headers: H, body: JSON.stringify({ release: { name: rel, rulesetName: rs.name } }) });
if (!up.ok) fail(`No pude activar las reglas (${up.status}): ${JSON.stringify((await up.json()).error)}`);
console.log(`::notice::✅ Reglas publicadas en Firebase (${rs.name.split('/').pop()})`);
