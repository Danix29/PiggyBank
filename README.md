<div align="center">

[![Español](https://img.shields.io/badge/Idioma-Espa%C3%B1ol-FF9EB0?style=flat-square&labelColor=0D0D0D)](README.md) [![English](https://img.shields.io/badge/Language-English-161616?style=flat-square)](README.en.md)

</div>

<div align="center">

<img src="docs/images/hero-banner.png" alt="PiggyBank — Finanzas personales en piloto automático, 100 % local y sin credenciales bancarias" width="100%" />

<br /><br />

<a href="https://github.com/Danix29/PiggyBank/releases/latest">
  <img src="https://img.shields.io/github/v/release/Danix29/PiggyBank?style=for-the-badge&color=FF9EB0&labelColor=0D0D0D&label=Versi%C3%B3n" alt="Última versión" />
</a>
<a href="https://github.com/Danix29/PiggyBank/actions/workflows/ci.yml">
  <img src="https://img.shields.io/github/actions/workflow/status/Danix29/PiggyBank/ci.yml?branch=main&style=for-the-badge&label=CI&labelColor=0D0D0D" alt="Estado de CI" />
</a>
<img src="https://img.shields.io/badge/Android-12%2B%20(API%2031)-3987E5?style=for-the-badge&labelColor=0D0D0D&logo=android&logoColor=white" alt="Android 12+" />
<img src="https://img.shields.io/badge/Kotlin-Compose%20%2B%20Room-9887EF?style=for-the-badge&labelColor=0D0D0D&logo=kotlin&logoColor=white" alt="Kotlin, Jetpack Compose y Room" />
<img src="https://img.shields.io/badge/Privacidad-100%25%20local-0AAC23?style=for-the-badge&labelColor=0D0D0D" alt="100 % local" />
<img src="https://img.shields.io/badge/Tema-Negro%20AMOLED-FF9EB0?style=for-the-badge&labelColor=0D0D0D" alt="Tema negro AMOLED" />
<a href="LICENSE"><img src="https://img.shields.io/badge/License-MIT-0AAC23?style=for-the-badge&labelColor=0D0D0D" alt="License MIT" /></a>

<br /><br />

[**Por qué PiggyBank**](#por-que) · [**Demo**](#demo) · [**Funcionalidades**](#funcionalidades) · [**Batería y RAM**](#eficiencia) · [**Arquitectura**](#arquitectura) · [**Instalación y uso**](#instalacion) · [**Excel y Sheets**](#excel) · [**Privacidad**](#privacidad) · [**FAQ**](#faq)

<br />

<a href="https://github.com/Danix29/PiggyBank/releases/latest">
  <img src="https://img.shields.io/badge/Descargar%20APK%20firmado-%C3%9Altima%20Release-FF9EB0?style=for-the-badge&labelColor=1C1C1C&logo=github&logoColor=white" alt="Descargar último APK firmado" />
</a>

</div>

---

<a id="por-que"></a>

## 💡 ¿Por qué nace PiggyBank?

La mayoría de las apps de finanzas personales te obligan a elegir entre tres malos caminos: **entregar tus credenciales bancarias** a un agregador externo, **pagar una suscripción** para ver tus propios datos en la nube de otro, o **apuntar cada café a mano** en una hoja de cálculo.

**PiggyBank** nació para resolver exactamente eso de forma distinta:

- **Sin contraseñas bancarias ni PSD2 caducando cada 90 días:** lee las notificaciones de pago que ya llegan a tu móvil desde tus bancos y carteras.
- **Sin pagos duplicados:** si pagas con Google Wallet o Samsung Wallet y 5 segundos después avisa tu banco, los fusiona automáticamente en un solo movimiento — y si compras dos cafés idénticos seguidos, los mantiene como dos.
- **Sin servidores de terceros:** tu historial financiero vive solo en tu móvil (y, si tú quieres, en tu propia hoja privada de Google y tu Excel de Windows).
- **Diseñada para no gastar batería:** un servicio de notificaciones vive 24/7 en Android, así que cada decisión técnica prioriza **cero polling** y **mínima memoria en segundo plano**.
- **Legible para todos:** tema **negro AMOLED puro** (`#000000`), modo claro y automático, y paleta **azul/coral apta para daltonismo** en gráficas y movimientos.

| Característica | PiggyBank | Apps agregadoras | Excel manual |
| :--- | :---: | :---: | :---: |
| Credenciales bancarias | ❌ No las pide | ⚠️ Sí (o token PSD2) | ❌ No |
| Datos en servidor de terceros | ❌ Nunca (100 % local) | ⚠️ Sí | ❌ No |
| Registro automático en tiempo real | ✅ Vía notificaciones | ✅ Con retraso de horas/días | ❌ Todo manual |
| Fusión wallet + banco reversible | ✅ 1 a 1 y deshacible | ❌ No aplica | ❌ No |
| Extractos PDF, CSV y `.xlsx` | ✅ Lectura en el móvil | ⚠️ Limitado | ⚠️ Importación manual |
| Seguimiento de inversiones | ✅ Fondos, ETFs, cripto y planes | ⚠️ Parcial o de pago | ⚠️ Fórmulas manuales |
| Suscripción o anuncios | ❌ Cero | ⚠️ Freemium / publicidad | ❌ Cero |

> [!IMPORTANT]
> PiggyBank **no se conecta a tus bancos**, **no pide tu contraseña** y **no tiene servidor propio**. Todo el análisis, la lectura de extractos, el cifrado de copias y la clasificación de comercios ocurren íntegramente en tu teléfono.

---

<a id="demo"></a>

## 📸 Demo visual interactiva

> *Las capturas de muestra utilizan exclusivamente **datos sintéticos** (sin cuentas ni movimientos reales).*

### 1. Inicio y Historial — Control diario sin fricción

<p align="center">
  <img src="docs/images/demo-home-and-history.png" alt="Pantallas de Inicio e Historial de PiggyBank en negro AMOLED" width="100%" />
</p>

<details>
<summary><b>🔎 Explorar qué muestran Inicio e Historial</b></summary>

- **Inicio (izquierda):**
  - Balance neto mensual con botón de **modo discreto** (icono de ojo) para ocultar todos los importes (`•••• €`) en público.
  - Presupuesto diario disponible (*«Te quedan 38,50 € al día»*) y comparativa rápida con el mes anterior.
  - Tarjeta de **Patrimonio total** (liquidez + inversiones) con barra proporcional y desglose por categoría.
  - Bloques personalizables: puedes elegir qué secciones ver y en qué orden.
  - Revisión rápida cuando hay dudas de duplicado, importe o divisa, y resumen semanal los lunes (sin notificación push).
- **Historial (derecha):**
  - Buscador instantáneo por concepto, categoría, cuenta, nota, importe o rango de fechas.
  - Chips combinables (**Gastos**, **Ingresos**, **Por revisar**, **Etiquetas**, cuentas y periodo) con total filtrado.
  - Gestos de **deslizar** para borrar (con *Deshacer* en el snackbar) o categorizar, más **selección múltiple** por pulsación larga.
  - Botón `+` flotante para gastos manuales, traspasos entre cuentas o adjuntar la foto cifrada de un tique.

</details>

### 2. Inversiones y Análisis — Patrimonio y tendencias en un vistazo

<p align="center">
  <img src="docs/images/demo-investments-and-analysis.png" alt="Pantallas de Inversiones y Análisis de PiggyBank en negro AMOLED" width="100%" />
</p>

<details>
<summary><b>🔎 Explorar qué muestran Inversiones y Análisis</b></summary>

- **Inversiones (izquierda):**
  - Valor total de cartera, ganancia/pérdida absoluta y porcentual, aportado acumulado y variación de la última sesión.
  - Curva histórica de patrimonio (se guarda un punto ligero al día **solo cuando abres la app**).
  - Activos agrupados por **cartera** (MyInvestor, Trade Republic, planes manuales, etc.), con soporte de **fondos indexados (ISIN)**, **ETFs/acciones**, **criptomonedas** y **planes/PIAS**.
  - Estimación automática de participaciones a partir de cada aportación (siempre editable a cifras exactas del bróker), dividendos, ventas/traspasos, reparto objetivo y comparación con índice.
  - Cotizaciones públicas consultadas en primer plano (Yahoo Finance, Financial Times, CoinGecko y Stooq) y canceladas al instante si sales de la app.
- **Análisis (derecha):**
  - Comparativa mensual de **Ingresos y gastos** (6 y 12 meses) con barra interactiva.
  - **Ritmo de gasto** acumulado frente al mes anterior y **previsión a fin de mes** sumando recibos pendientes.
  - **Resumen anual**, calendario neto por día, comparativa entre meses o años, ficha por comercio, detección de gastos atípicos, tasa de ahorro, coste por ámbito y exportación de **informe mensual en PDF**.

</details>

### 3. Planificación y Ajustes — Alertas útiles, tema AMOLED y control total

<p align="center">
  <img src="docs/images/demo-planning-and-security.png" alt="Pantallas de Plan y Ajustes de PiggyBank en negro AMOLED" width="100%" />
</p>

<details>
<summary><b>🔎 Explorar qué muestran Plan y Ajustes</b></summary>

- **Plan (izquierda):**
  - **Pagos e ingresos recurrentes** (semanal, quincenal, mensual, bimestral, trimestral, semestral, anual, pausa y fecha de fin).
  - Aviso destacado en ámbar si una cuenta no tendrá saldo suficiente antes del próximo cobro o si una suscripción sube de precio.
  - **Metas de ahorro** con barra de progreso y cálculo de ahorro mensual necesario, fondo de emergencia, lista de compras previstas, deudas, gastos compartidos y modo viaje.
  - **Presupuestos del mes** globales o por categoría con arrastre opcional (*rollover*).
- **Ajustes (derecha):**
  - Selector de tema de 3 posiciones: **Claro · Automático · Negro AMOLED**.
  - Interruptor maestro para activar/desactivar el lector y **toggles individuales por banco/wallet**.
  - Bloqueo con huella/credencial (`FLAG_SECURE`), autobloqueo configurable, modo discreto, notificaciones privadas sin importes y re-autenticación antes de acciones destructivas.
  - **Copia de seguridad cifrada** (`.piggybank`), copia automática al abrir en una carpeta elegida y **sincronización opcional con Google Sheets / Excel mediante QR**.

</details>

---

<a id="funcionalidades"></a>

## ✨ Funcionalidades completas

<details>
<summary><b>📲 Captura automática inteligente (14 bancos y carteras)</b></summary>

Bancos y wallets soportados en [`Source`](core/src/main/kotlin/io/github/danix29/piggybank/core/Notice.kt):

| Bancos y neobancos | Carteras y pagos |
| :--- | :--- |
| B100 · Santander · Revolut · Trade Republic · MyInvestor · BBVA · CaixaBank · ING · Openbank · N26 · Wise · PayPal | Google Wallet · Samsung Wallet |

- **Filtrado previo estricto:** cualquier notificación de otra app se descarta por nombre de paquete antes de leer su contenido.
- **Fusión inteligente y reversible:** cada movimiento guarda sus partes (`PartEntity`), de modo que cualquier unión entre wallet y banco puede separarse con un toque.
- **Retenciones y devoluciones:** marca retenciones provisionales (gasolineras, hoteles) y vincula devoluciones parciales o totales a la compra original.
- **Enseñar avisos nuevos:** si un banco cambia el texto de una notificación, puedes marcar el importe y el comercio en el aviso para crear una plantilla de lectura local, convertirlo en movimiento en un toque o copiar una versión anonimizada.
- **Detección de silencio y pagos rechazados:** ignora pagos denegados/OTP/publicidad y avisa al abrir la app si una entidad activa lleva muchos días sin enviar avisos.

</details>

<details>
<summary><b>🧾 Movimientos, categorías propias, reglas y tiques cifrados</b></summary>

- **Categorías personalizadas y subcategorías** (con icono, color y fusión de categorías).
- **Aprendizaje y reglas avanzadas:** aprende al corregir, sugiere reglas al repetir una corrección, permite reglas por comercio, cuenta o importe, nombres limpios de comercio y explicación de por qué se asignó cada categoría.
- **Revisión rápida de «Otros»:** clasifica movimientos pendientes uno tras otro en segundos.
- **División de pagos (*split*)**, **etiquetas libres** (p. ej. `#Japón 2027`), **notas**, **traspasos manuales**, **exclusión de estadísticas**, **duplicar**, **autocompletado** y **deshacer rápido**.
- **Fotos de tiques cifradas:** cada foto se cifra con AES-GCM y una clave guardada en `AndroidKeyStore`, y se elimina al borrar el movimiento.

</details>

<details>
<summary><b>📈 Inversiones y evolución del patrimonio</b></summary>

- Soporta **fondos indexados (ISIN con dígito de control Luhn)**, **ETFs y acciones**, **criptomonedas** y **planes de pensiones / seguros de ahorro** (valor manual editable).
- **Estimación automática de participaciones:** al llegar una aportación o importar un extracto, suma el capital y estima las participaciones usando el último precio (o el histórico semanal aproximado para aportaciones antiguas). Siempre puedes marcar las participaciones como exactas.
- **Análisis de cartera:** curva de patrimonio, **rentabilidad anualizada (XIRR)**, dividendos, plusvalías realizadas en ventas/traspasos, reparto por tipo y desviación respecto al **reparto objetivo**, más comparación con un índice.
- **Múltiples fuentes públicas de cotización:** Yahoo Finance con respaldo automático en Financial Times (fondos por ISIN), CoinGecko (cripto) y Stooq, más conversión a EUR y detección de cotizaciones en céntimos (`GBp`/`GBX`/`ZAc`/`ILA`).
- **Coste 0 en segundo plano:** solo se consultan con la app abierta y desbloqueada; salir cancela al instante cualquier conexión HTTP.

</details>

<details>
<summary><b>📊 Análisis profundo, presupuestos, metas y deudas</b></summary>

- **Análisis:** calendario neto diario, barras ingresos/gastos (6 y 12 meses), ritmo de gasto con previsión a fin de mes, comparativa de dos meses o años, media/tendencia por categoría, ficha de comercios, detección de gastos atípicos, separación fijo/variable, tasa de ahorro, gasto por día de la semana, resumen semanal de lunes, **informe mensual en PDF** y **exportación a CSV**.
- **Planificación:** alertas de saldo insuficiente antes de un cobro, detección de subidas de precio en suscripciones, coste anual de suscripciones, calendario de 30 días, previsión de saldo día a día, presupuestos con arrastre opcional y aviso configurable.
- **Objetivos y vida real:** metas de ahorro con cuota mensual necesaria, simulador, fondo de emergencia en meses de gasto, lista de compras previstas, seguimiento de deudas, gastos compartidos (con propuesta de saldarlos mediante Bizum) y **modo viaje** con presupuesto y divisa propios.

</details>

<details>
<summary><b>📄 Extractos bancarios (PDF, CSV y Excel `.xlsx`)</b></summary>

- Abre extractos desde Ajustes o **compartiéndolos directamente desde la app del banco** (`ACTION_SEND`, `ACTION_SEND_MULTIPLE` y `ACTION_VIEW`).
- Lector **PDF** (`pdfbox-android` con caché mixta limitada a 2 MB en RAM), **CSV** (UTF-8 y Windows-1252) y **`.xlsx`** ligero escrito en Kotlin puro sin librerías pesadas.
- **Vista previa y selección de filas** antes de importar, detección automática de cuenta por IBAN, lectura de **ISIN y participaciones exactas**, comprobación de que los saldos cuadran y **deshacer importación** por lote.

</details>

<details>
<summary><b>🔐 Seguridad, privacidad y copias de seguridad</b></summary>

- **Bloqueo biométrico / credencial del dispositivo** con `FLAG_SECURE` aplicado antes del primer frame (sin capturas ni vista previa en apps recientes), tiempo de autobloqueo configurable y re-autenticación antes de acciones destructivas.
- **Modo discreto** (oculta importes con un toque) y **notificaciones privadas** sin cifras en la pantalla bloqueada.
- **Copia de seguridad cifrada (`.piggybank`):** PBKDF2-HMAC-SHA256 (210.000 iteraciones) + AES-256-GCM con autenticación de cabecera (AAD), sin incluir texto crudo de notificaciones ni el secreto de sincronización.
- **Clave de recuperación poscuántica (opcional):** con X25519 + ML-KEM-768 el móvil cifra las copias automáticas guardando solo la clave pública. Las actualizaciones van firmadas con ML-DSA-65. Detalle y límites en [`docs/cifrado-en-reposo.md`](docs/cifrado-en-reposo.md).
- **Copia automática al abrir la app** en una carpeta elegida (rotación de las 4 más recientes), vista previa antes de restaurar y opción de **fusionar** o **sustituir todo**.
- **Idiomas:** interfaz en español y recursos preparados en inglés (`values-en/strings.xml`).

</details>

---

<a id="eficiencia"></a>

## 🔋 Máxima eficiencia en segundo plano (RAM y batería)

Dado que `NoticeListener` permanece registrado por Android para capturar tus pagos al instante, la app está diseñada para que su huella en reposo sea mínima:

| Técnica | Efecto real en batería y memoria |
| :--- | :--- |
| `disabled_filter_types="ongoing"` en el manifiesto | Android ni siquiera despierta la app para música, navegación o descargas. |
| Filtro por `HashSet` de paquetes antes de leer `extras` | Las notificaciones ajenas se descartan sin deserializar su `Bundle` ni tocar preferencias. |
| Arranque en frío con `WorkHints` | Si no hay avisos ni envíos pendientes, SQLite **ni siquiera se abre** al reiniciar el proceso. |
| `PiggyDatabase` con `setAutoCloseTimeout(2 min)` | Room cierra la conexión y libera el caché de SQLite tras 2 minutos de inactividad. |
| `WorkManager` bajo demanda + initializers eliminados | Se quitan `WorkManagerInitializer`, `EmojiCompatInitializer` y `ProcessLifecycleInitializer` del arranque. |
| `SyncWorker` con límites y errores permanentes | No reintenta en bucle ante errores `403`/`404`/`denied`, limita reintentos, comprime lotes grandes y permite **solo Wi-Fi**. |
| `Debounce` de alertas + consultas SQL agregadas | Una ráfaga wallet+banco ejecuta una sola comprobación con `SUM` en SQL sin cargar toda la historia. |
| `MainActivity.finish()` tras el bloqueo | Al pasar a segundo plano y bloquearse, la pantalla de Compose se libera entera de RAM. |
| Cotizaciones, patrimonio y copias solo en primer plano | Todo se lanza ligado al ciclo de vida de la pantalla y se cancela al salir. |
| Interruptor maestro del lector | Permite desactivar `NoticeListener` en el sistema si solo usas extractos o registro manual. |
| Baseline Profile (`baseline-prof.txt`) | Arranque en frío y scroll más rápidos en Compose sin añadir consumo en reposo. |

---

<a id="arquitectura"></a>

## 🏗️ Arquitectura y módulos

```mermaid
flowchart LR
    subgraph PHONE["Móvil Android (100 % local)"]
        NOTIF["Avisos bancarios y wallets"] --> LISTENER["NoticeListener"]
        FILES["Extractos PDF / CSV / XLSX"] --> READER["StatementReader"]
        LISTENER --> LEDGER["Ledger + core Kotlin"]
        READER --> LEDGER
        LEDGER --> DB[("Room SQLite")]
        DB --> UI["Jetpack Compose UI"]
        UI --> QUOTES["QuoteClient (solo al abrir)"]
        UI --> BACKUP["Backup AES-256-GCM"]
    end

    subgraph MARKET["Cotizaciones públicas"]
        YAHOO["Yahoo Finance / FT / CoinGecko / Stooq"]
    end

    subgraph OPTIONAL["Sincronización opcional"]
        BRIDGE["Google Apps Script (Code.gs)"]
        SHEET[("Google Sheet privada")]
        DESKTOP["PC Windows (piggybank_desktop)"]
        EXCEL[("Excel local (.xlsx)")]
    end

    QUOTES -- "Solo símbolo o ISIN" --> YAHOO
    DB -- "SyncWorker cifrado (sin texto de aviso)" --> BRIDGE
    BRIDGE <--> SHEET
    SHEET <--> DESKTOP
    DESKTOP <--> EXCEL
```

| Módulo | Contenido |
| :--- | :--- |
| [`core/`](core) | Reglas en Kotlin puro: importes, lectura de avisos, plantillas, deduplicación, categorías, presupuestos, metas, inversiones, rentabilidad y lector `.xlsx`. |
| [`app/`](app) | Aplicación Android: Jetpack Compose (Material 3), Room (esquema v7 con migraciones `1→7`), WorkManager bajo demanda, PDFBox, copias cifradas e informe PDF. |
| [`bridge/`](bridge) | Google Apps Script (`Code.gs`) para una hoja privada propia: autenticación por hash SHA-256 en tiempo constante, protección contra fórmulas, compresión gzip, pestaña `Inversiones`, ediciones bidireccionales y archivo histórico. |
| [`desktop/`](desktop) | Herramienta Python para Windows que sincroniza la hoja con tu Excel mediante Excel COM sobre una **copia de trabajo verificada** (comprueba sumas y errores de fórmula y guarda 10 copias de respaldo). |
| [`scripts/`](scripts) | Utilidades PowerShell para generar clave de firma (`new-signing-key.ps1`), auditar privacidad (`privacy-check.ps1`) y publicar releases firmadas (`release.ps1`). |

---

<a id="instalacion"></a>

## 📲 Instrucciones de instalación y uso

<details open>
<summary><b>1. Instalar en Android (2 minutos)</b></summary>

1. Descarga `piggybank.apk` desde la [**última Release**](https://github.com/Danix29/PiggyBank/releases/latest) e instálalo.
   - *Las futuras actualizaciones se comprueban al abrir la app y verifican el SHA-256 y la firma antes de instalar.*
2. Abre PiggyBank y sigue la tarjeta **«Para empezar»**:
   - **Leer los avisos del banco:** concede acceso a notificaciones.
   - **Enviarte alertas:** permite notificaciones (Android 13+).
   - **Funcionar en segundo plano:** quita la restricción de batería para evitar que el sistema cierre el lector.
3. Activa en **Ajustes → Apps que escucho** únicamente los bancos y carteras que utilices.
4. *(Opcional)* Importa tus extractos antiguos (PDF, CSV o `.xlsx`) o compártelos directamente desde la app de tu banco.
5. *(Opcional)* Configura tus **saldos**, **pagos recurrentes**, **inversiones** y una **copia de seguridad cifrada**.

> [!TIP]
> **Android 13 o superior:** si el interruptor de acceso a notificaciones aparece bloqueado, abre *Info de la app → menú ⋮ → «Permitir ajustes restringidos»* y vuelve a intentarlo.

**Atajos rápidos incluidos:**
- Mantén pulsado el icono de PiggyBank para **Añadir gasto**, **Añadir extracto** o abrir **Inversiones**.
- Añade el botón **«Añadir gasto»** en los **Ajustes Rápidos** de Android (no ejecuta nada en segundo plano hasta que lo pulsas).

</details>

<a id="excel"></a>

<details>
<summary><b>2. Sincronización opcional con Google Sheets y Excel (Windows)</b></summary>

La app funciona completamente sola. Si además quieres tener tus movimientos y el resumen de inversiones en un Excel local:

1. **Instala la herramienta en tu usuario de Windows** (sin permisos de administrador; restringe los permisos de `~/.piggybank` a tu usuario):
   ```powershell
   powershell -ExecutionPolicy Bypass -File desktop\install.ps1
   ```
   *(Añade `-OnACOnly` si usas portátil y prefieres que no se ejecute con batería.)*
2. **Prepara y vincula tu Google Sheet privada:**
   ```powershell
   python -m piggybank_desktop prepare   # genera ~/.piggybank/pegar-en-google.txt (solo el hash del secreto)
   # Pega el código en Extensiones → Apps Script de tu Google Sheet y publícalo como aplicación web
   python -m piggybank_desktop connect "https://script.google.com/macros/s/.../exec"
   python -m piggybank_desktop qr        # escanea el QR desde Ajustes → Sincronización
   ```
3. **Comandos útiles del cliente de escritorio:**

| Comando | Qué hace |
| :--- | :--- |
| `python -m piggybank_desktop sync` | Sincroniza cambios (también corre cada 2 h vía tarea programada). |
| `python -m piggybank_desktop sync --dry-run` | Simula qué cambios se aplicarían sin tocar el Excel. |
| `python -m piggybank_desktop header` | Guarda los títulos de columna para no escribir si cambia la estructura. |
| `python -m piggybank_desktop check` | Compara recuento de filas y suma de importes entre Sheet y Excel. |
| `python -m piggybank_desktop archive [años]` | Mueve filas antiguas (por defecto > 2 años) a la pestaña `Archivo`. |
| `python -m piggybank_desktop rotate` | Genera un nuevo secreto y un nuevo `Code.gs` para rotar la clave. |

*Cada edición del Excel se realiza sobre una copia temporal, desactiva macros, comprueba que las fórmulas siguen sin errores, mantiene **10 copias de seguridad** y nunca pisa tus notas manuales del Excel.*

</details>

<details>
<summary><b>3. Compilar, probar y publicar desde el código fuente</b></summary>

Requiere **JDK 17**, **Android SDK** (Node 22 para el puente y Python 3.11+ para escritorio).

```bash
# Tests de lógica pura (core) y Android (Robolectric + Compose)
./gradlew :core:test :app:testDebugUnitTest

# Compilar APK de depuración
./gradlew :app:assembleDebug

# Tests del puente Google Apps Script
node --test bridge/code.test.mjs

# Tests del cliente de escritorio Windows
python -m pytest desktop
```

Más documentación (rendimiento, pruebas, publicación, sintaxis de búsqueda, herramienta de escritorio…): [docs/](docs/README.md).

En Windows, para firmar y publicar versiones propias:

```powershell
.\scripts\new-signing-key.ps1                       # genera la clave fuera del repo (~/.piggybank)
.\scripts\privacy-check.ps1                         # comprueba que no hay datos privados en git
.\scripts\release.ps1 -Notes "Cambios" -DryRun      # prueba y firma sin publicar
.\scripts\release.ps1 -Notes "Cambios" -PreRelease  # publica en canal de pruebas
```

</details>

---

<a id="privacidad"></a>

## 🔒 Privacidad y transparencia

| Dato | Dónde vive | ¿Sale del móvil? |
| :--- | :--- | :--- |
| Texto crudo de las notificaciones bancarias | Solo en Room (`notice`), purgado a los 90 días | ❌ **Nunca** |
| Fotos de tiques | Almacenamiento interno cifrado con `AndroidKeyStore` | ❌ **Nunca** |
| Secreto del bridge y contraseña de auto-backup | Cifrados con `AndroidKeyStore` (AES-256-GCM) | ❌ **Nunca** |
| Movimientos (fecha, concepto, categoría, importe, cuenta, nota) | Room local | Solo si activas tu Google Sheet privada |
| Cotizaciones de inversión | Caché local en Room | Solo sale el símbolo o ISIN público (nunca unidades ni dinero) |
| Registros (`Log`) | Solo nombre de clase de excepción o contadores | ❌ Nunca incluyen importes ni comercios |

- `allowBackup="false"`, `dataExtractionRules` excluye base de datos y preferencias de copias en la nube, y `usesCleartextTraffic="false"`.
- Todas las cadenas y datos de los tests son sintéticos.
- El análisis sobre cifrado completo de SQLite en reposo con SQLCipher está documentado en [`docs/cifrado-en-reposo.md`](docs/cifrado-en-reposo.md).

---

<a id="faq"></a>

## ❓ Preguntas frecuentes

<details>
<summary><b>¿Necesito dar mi usuario o contraseña del banco?</b></summary>

No. PiggyBank únicamente lee las notificaciones de los bancos y carteras que tú actives en Ajustes (y los extractos que decidas importar).
</details>

<details>
<summary><b>¿Cuánto gasta en batería por estar escuchando notificaciones?</b></summary>

Prácticamente nada. No hace polling, ignora notificaciones continuas desde el propio sistema operativo, descarta apps ajenas sin abrir su contenido, no abre SQLite al arrancar si no hay pendientes, cierra la base de datos tras 2 minutos de inactividad y libera la interfaz de Compose en segundo plano.
</details>

<details>
<summary><b>Si pago con Google Wallet y también avisa mi banco, ¿se duplica?</b></summary>

No. El deduplicador empareja ambos avisos dentro de una ventana de tiempo y tarjeta compatible en un único movimiento (priorizando los datos del banco sobre la cartera). Si dos avisos iguales resultan dudosos, te pregunta; y cualquier fusión se puede deshacer.
</details>

<details>
<summary><b>¿Tengo que usar Google Sheets o Excel obligatoriamente?</b></summary>

No. La sincronización es 100 % opcional. PiggyBank funciona de forma autónoma en el móvil con todas sus gráficas, alertas, inversiones y copias de seguridad cifradas.
</details>

<details>
<summary><b>¿Cómo paso mis datos a otro móvil?</b></summary>

En *Ajustes → Copia de seguridad*, guarda una copia `.piggybank` protegida con tu contraseña (o activa la copia automática en una carpeta propia). En el móvil nuevo, pulsa *Restaurar*, revisa la vista previa y elige *Sustituir todo* o *Añadir solo lo que falte*.
</details>

<details>
<summary><b>¿Por qué las inversiones no se actualizan en segundo plano?</b></summary>

Por diseño. Consultar precios periódicamente en segundo plano gastaría batería y red sin necesidad. Las cotizaciones se refrescan automáticamente cuando abres la app (respetando la frecuencia de cada activo: 5 min para ETFs/cripto y 6 h para fondos) y se cancelan al instante si sales.
</details>

---

<div align="center">

<img src="docs/images/logo.svg" width="44" height="44" alt="PiggyBank" />

**PiggyBank** — Tus finanzas, en tu móvil y bajo tu control.

</div>
