// Pruebas de firestore.rules contra el emulador. No tocan la base de datos real.
import { test, before, beforeEach, after } from 'node:test';
import { readFileSync } from 'node:fs';
import { createHash } from 'node:crypto';
import { initializeTestEnvironment, assertSucceeds as ok, assertFails as no } from '@firebase/rules-unit-testing';
import { doc, setDoc, updateDoc, getDoc, getDocs, deleteDoc, writeBatch, arrayUnion, arrayRemove, collection, collectionGroup } from 'firebase/firestore';

const sha = s => createHash('sha256').update(s).digest('hex');
const FIRST = 'AAAA-BBBB-CCCC-DDDD-EEEE', NEW = 'FFFF-GGGG-HHHH-JJJJ-KKKK', F1 = 'SAMA-SAMA-SAMA', F2 = 'OTRA-OTRA-OTRA';
let env;
const db = u => env.authenticatedContext(u).firestore();
const fam = (u, f = F1) => doc(db(u), 'families', f);
const adm = u => doc(db(u), 'admin', 'config');
const claim = (u, k, f = F1) => setDoc(doc(db(u), 'families', f, 'claims', u), { k, t: 1 });
const join = (u, f = F1) => setDoc(doc(db(u), 'families', f, 'members', u), { name: u, t: 1 });
const setKey = (u, k, f = F1) => { const d = db(u), b = writeBatch(d); b.set(doc(d, 'families', f, 'private', 'key'), { h: sha(k), t: 2 }); b.update(doc(d, 'families', f), { keyAt: 2 }); return b.commit(); };
const enter = async (u, k, f = F1) => { await claim(u, k, f); await updateDoc(fam(u, f), { admins: arrayUnion(u) }); };

before(async () => {
  // La huella real se cambia por la de una clave de prueba
  const src = readFileSync('../firestore.rules', 'utf8'), rules = src.replace(/'[0-9a-f]{64}'/g, `'${sha(FIRST)}'`);
  if (rules === src) throw new Error('no encontré la huella');
  env = await initializeTestEnvironment({ projectId: 'demo-llanto', firestore: { rules } });
});
after(() => env.cleanup());
beforeEach(async () => {
  await env.clearFirestore();
  await env.withSecurityRulesDisabled(async c => {
    const d = c.firestore();
    await setDoc(doc(d, 'admin/config'), { uids: ['viejo'], fam: F1, t: 1 });
    for (const [f, o, m] of [[F1, 'viejo', ['viejo', 'nuevo', 'papa']], [F2, 'otra', ['otra', 'tia']]]) {
      await setDoc(doc(d, 'families', f), { owner: o, t: 1 });
      for (const u of m) await setDoc(doc(d, 'families', f, 'members', u), { name: u, t: 1 });
    }
  });
});

test('con la primera clave, el celular nuevo recupera administradora y superadmin', async () => {
  await no(getDocs(collection(db('nuevo'), 'families', F1, 'members')));
  await ok(claim('nuevo', FIRST));
  await ok(updateDoc(fam('nuevo'), { admins: arrayUnion('nuevo') }));
  await ok(updateDoc(adm('nuevo'), { uids: arrayUnion('nuevo') }));
  await ok(deleteDoc(doc(db('nuevo'), 'families', F1, 'claims', 'nuevo')));
  await ok(getDocs(collection(db('nuevo'), 'families', F1, 'members')));
  await ok(getDocs(collectionGroup(db('nuevo'), 'members')));
  await ok(updateDoc(fam('nuevo'), { owner: 'nuevo', admins: arrayUnion('nuevo', 'viejo') }));
  await ok(getDocs(collection(db('viejo'), 'families', F1, 'members')));   // el anterior sigue siendo ella
});
test('sin clave o con una mala nadie entra', async () => {
  await no(claim('papa', 'ZZZZ-ZZZZ-ZZZZ-ZZZZ-ZZZZ'));
  await no(updateDoc(fam('papa'), { admins: arrayUnion('papa') }));
  await no(updateDoc(fam('papa'), { owner: 'papa' }));
  await no(updateDoc(adm('papa'), { uids: arrayUnion('papa') }));
  await no(claim('extrano', FIRST));                                      // no es de la familia
});
test('la clave solo agrega el propio celular y no toca nada más', async () => {
  await claim('nuevo', FIRST);
  await no(updateDoc(fam('nuevo'), { admins: arrayUnion('papa') }));
  await no(updateDoc(fam('nuevo'), { owner: 'nuevo' }));
  await no(updateDoc(fam('nuevo'), { admins: arrayUnion('nuevo'), blocked: ['viejo'] }));
  await no(updateDoc(adm('nuevo'), { uids: arrayUnion('nuevo') }));        // primero debe ser administradora
});
test('la primera clave no sirve en otras familias', async () => { await no(claim('tia', FIRST, F2)); });
test('nadie puede leer claves ni huellas', async () => {
  await claim('nuevo', FIRST); await ok(setKey('viejo', NEW));
  for (const u of ['viejo', 'nuevo', 'papa']) {
    await no(getDoc(doc(db(u), 'families', F1, 'private', 'key')));
    await no(getDoc(doc(db(u), 'families', F1, 'claims', 'nuevo')));
  }
});
test('al crear una clave nueva, la anterior deja de servir', async () => {
  await claim('papa', FIRST); await ok(setKey('viejo', NEW));
  await no(updateDoc(fam('papa'), { admins: arrayUnion('papa') }));        // papelito con la clave vieja
  await no(claim('nuevo', FIRST)); await ok(enter('nuevo', NEW));
});
test('otra familia usa su clave y no queda como superadmin', async () => {
  await no(setKey('tia', NEW, F2)); await ok(setKey('otra', NEW, F2)); await ok(enter('tia', NEW, F2));
  await no(updateDoc(adm('tia'), { uids: arrayUnion('tia') }));
  await no(getDocs(collectionGroup(db('tia'), 'members')));
});
test('quitar un celular le cierra todo, y no se puede agregar el de otra persona', async () => {
  await enter('nuevo', FIRST);
  await no(updateDoc(fam('viejo'), { admins: arrayUnion('papa') }));
  await no(updateDoc(fam('viejo'), { owner: 'papa' }));
  await ok(updateDoc(fam('viejo'), { blocked: arrayUnion('nuevo'), admins: arrayRemove('nuevo') }));
  await no(claim('nuevo', FIRST)); await no(join('nuevo'));
});
test('lo de siempre sigue igual', async () => {
  await ok(setDoc(doc(db('papa'), 'families', F1, 'events', 'e1'), { id: 'e1', type: 'feed', t: 5 }));
  await no(getDoc(doc(db('tia'), 'families', F1, 'events', 'e1')));
  await ok(updateDoc(fam('viejo'), { cleanupDays: 30 }));
  await ok(join('ana', 'NUEV-NUEV-NUEV'));
  await ok(setDoc(fam('ana', 'NUEV-NUEV-NUEV'), { owner: 'ana', t: 1 }));
});
