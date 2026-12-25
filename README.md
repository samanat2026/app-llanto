# ¿Qué tiene? — App de llantos compartida

PWA que sugiere por qué llora la bebé (hambre, sueño, pañal, frío/calor, otro) y aprende con cada llanto que marca cualquiera de los cuidadores.

## Uso (todo en un toque)
- **Está llorando**: graba 6 s, analiza el llanto en el celular y muestra la causa más probable. Si estaba dormida, la pasa a despierta sola.
- **¿Qué la calmó?**: un toque. Hambre, Pañal o Sueño también registran la toma, el cambio o la siesta.
- **🍼 Comió / 😴 Se durmió–☀️ Se despertó / 🧷 Pañal**: un toque. "Fue hace 15 min" corrige la hora.
- **😴 Se volvió a dormir**: si se despierta y se vuelve a dormir en menos de 15 min (sin comer en medio), es un *despertar breve*: sigue el mismo sueño, no cuenta como siesta nueva ni reinicia el tiempo despierta.
- **Indicación del pediatra** (toca la edad de la bebé): cada cuánto debe comer (por defecto 3 h, desde que empezó la toma anterior; de 7 pm a 6 am no aplica). El chip de la toma dice a qué hora le toca y el aviso llega con lo que pase primero: esto o lo que ella suele aguantar.
- **🤱😴 Comer y dormir**: si el llanto parece de sueño o hambre, sugiere darle seno para dormirla. El botón **Seno y se durmió** (también en Pendientes) registra que se durmió y la toma de seno, y aprende el llanto repartido entre sueño y hambre según cuánto llevaba sin comer y cuánto duró la toma.
- **Registros incompletos** (en el Resumen del día): se marca el rato en que nadie registró. La app no aprende de lo que cruza ese rato (tomas, ventanas despierta, pañales, siestas, noches, llantos) y no inventa sueño ni vigilia dentro de él.
- **📏 Su crecimiento**: se escriben solo peso (kg) y talla (cm) y el día; la edad sale de la fecha de nacimiento. Muestra peso/edad, talla/edad y peso/talla en las curvas de la OMS (0 a 5 años), con percentil y la clasificación de la Resolución 2465 de 2016. Las medidas van en un solo documento, `events/growth` (no vencen a los 120 días). Niña o niño se elige al tocar la edad.
- Lo que no se marque queda en **Pendientes**.
- Todos ven lo mismo en tiempo real y quién registró cada cosa. Sin señal, se guarda y se sube después.

## Archivos
- `index.html` — la app
- `oms.js` — tablas de la OMS (LMS) para las curvas de crecimiento
- `firebase-config.js` — configuración de Firebase (null = modo solo un celular)
- `firestore.rules` — reglas de seguridad para pegar en Firebase
- `sw.js`, `manifest.webmanifest`, `icon.svg` — instalación y modo sin internet

## Configurar Firebase
1. https://console.firebase.google.com → Agregar proyecto (sin Google Analytics).
2. Build → Authentication → Comenzar → Método de acceso → **Anónimo** → Habilitar.
3. Build → Firestore Database → Crear base de datos → ubicación `southamerica-east1` (o `us-east1`) → modo producción.
4. Firestore → pestaña **Reglas** → pegar `firestore.rules` → Publicar.
5. ⚙️ Configuración del proyecto → Tus apps → icono Web `</>` → registrar → copiar `firebaseConfig` a `firebase-config.js`.
6. Authentication → Configuración → **Dominios autorizados** → agregar `TU-USUARIO.github.io`.

## Reglas automáticas
Cada vez que cambia `firestore.rules` en `main`, GitHub Actions (**Reglas de Firebase**) las publica solo en Firebase. Si tienen un error, Firebase las rechaza y quedan las anteriores.
Necesita una vez el secreto `FIREBASE_SA` en GitHub (Settings → Secrets and variables → Actions) con el JSON completo de la cuenta de servicio (Firebase → ⚙️ Configuración del proyecto → Cuentas de servicio → Generar nueva clave privada).

## Primer uso
- La primera persona abre la app → escribe su nombre → **Crear familia nueva**.
- Menú ⋯ → **Invitar por WhatsApp**. Los demás abren el link, escriben su nombre y tocan **Unirme**.
- En cada celular: "Agregar a pantalla de inicio".

## Quién está en línea (solo la mamá)
- Quien crea la familia queda como administradora. En familias ya creadas, la mamá toca una vez **Menú ⋯ → 👑 Soy la mamá: activar mis opciones**.
- Después ve en el menú **🟢 Quién está en línea**: quién tiene la app abierta ahora y hace cuánto entró cada uno.
- Los demás cuidadores no ven esa lista (lo bloquean las reglas de Firestore).

## Panel de superadmin (solo la dueña de la app)
- Una sola vez, desde el celular de la dueña (que debe ser 👑 administradora de su familia): **Menú ⋯ → 🛡️ Activar panel de superadmin**. Eso crea `admin/config` en Firestore con el identificador de ese celular. Nadie más puede crearlo ni cambiarlo desde la app.
- Después: **Menú ⋯ → 🛡️ Panel de superadmin**. Muestra cuántas familias hay, cuáles están activas hoy o en la semana, sus cuidadores y hace cuánto entraron, registros por día (últimos 7 días), total de registros y llantos enseñados.
- El panel solo **cuenta** registros (consultas de conteo); no baja ni muestra lo que registró cada familia.
- **Si cambias de celular, de navegador o borras Chrome:** entra a la familia con el código y luego **Menú ⋯ → 👑 Soy la mamá** con tu clave de mamá. No hay que tocar Firebase.
- Solo si perdiste también la clave: en la consola de Firebase → Firestore → `admin` → `config` → campo `uids`, agrega el identificador del celular nuevo (en el celular nuevo entra a la familia: el identificador sale al final del Menú ⋯). Para volver a ser 👑, cambia también `owner` en `families/TU-CÓDIGO`.

## Clave de mamá (la misma persona en varios celulares)
- **Crear o cambiar:** Menú ⋯ → 🔑 Mi clave de mamá. **Usar en otro celular:** Menú ⋯ → 👑 Soy la mamá.
- Cada celular que entra con la clave se agrega a `admins` en `families/CÓDIGO`; `owner` es el que recibe los avisos (el último donde se activaron).
- En la nube solo está la huella SHA-256 (`private/key`), que nadie puede leer. La valida Firebase con `firestore.rules`; las pruebas están en `pruebas/reglas.test.mjs` y corren antes de publicar.

## Avisos para la mamá (notificaciones)
El archivo `worker/avisos.js` va en Cloudflare Workers (plan gratis) y cada 10 minutos revisa los registros y le avisa solo a la administradora: hora de comer, revisar el pañal, mucho tiempo despierta y que ya se va a despertar.
Necesita: la clave pública de Cloud Messaging en `firebase-config.js` (`FIREBASE_VAPID`), los secretos `FAM` y `SA_JSON` en el Worker y un Cron Trigger `*/10 * * * *`. En la app: Menú ⋯ → 🔔 Activar avisos.

## Privacidad
El audio se analiza en el celular y nunca se sube. En la nube solo quedan horas, etiquetas, el nombre de quien registró y unos números que describen el llanto. Solo entra quien tenga el código de familia.

## App del reloj (Galaxy Watch / Wear OS)

En `reloj/` está la app para el reloj (Java, sin librerías): Está llorando, pecho (izq/der, cambiar lado, terminar), tetero, pañal y se durmió/despertó (con despertar breve). Guarda en la misma Firebase con el mismo formato. Los llantos del reloj no llevan audio: el primer celular con la app abierta les calcula el contexto y la sugerencia (aparecen en Pendientes con ⌚).

GitHub Actions la compila sola en cada cambio y la publica en **Releases → reloj** (`app-llanto-reloj.apk`). Se instala desde el celular con *Wear Installer 2* (depuración inalámbrica del reloj).

## Celular que escucha (Llanto · Escucha)
App Android aparte (`escucha/`) para un celular que se queda cerca de la cuna. Escucha con la pantalla apagada (servicio en primer plano), detecta llanto en el mismo celular y guarda cada episodio en `cries` con `src: 'escucha'`: hora, fin, segundos llorando, volumen máximo y 15 números que describen cómo sonó. **El audio nunca se guarda ni se sube.**
- **La pasa a despierta**: si está registrada como dormida y llora de verdad (10 s de llanto dentro de 30 s; los quejidos cortos solo se registran), guarda un `wake` (`auto: 'heard'`, id = `w` + id del llanto) a la hora en que empezó. La app web hace lo mismo como respaldo si la abren en los 30 min siguientes. Se corrige con **😴 Siguió dormida**.
- APK: https://github.com/samanat2026/app-llanto/releases/download/escucha/app-llanto-escucha.apk (la compila `.github/workflows/escucha.yml`).
- En la app web: botón **🎙️ Lo que escuché** → resumen por día, línea de 24 h, "Lo que deduzco", cada llanto con sugerencia, "¿Por qué?", "¿Qué la calmó?" y "🚫 No era llanto".
