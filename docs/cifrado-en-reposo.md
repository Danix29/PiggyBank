# Cifrado de la base de datos en reposo (SQLCipher): evaluación

**Decisión: no se integra en 1.16.0.** Queda documentado para decidirlo con calma.

| Punto | Situación |
|---|---|
| Qué protege | Un volcado de `piggybank.db` sacado del móvil (copia de seguridad del sistema, root, móvil perdido y desbloqueado). Android ya cifra el almacenamiento con la pantalla bloqueada; la app tiene `allowBackup="false"` y bloqueo con huella. |
| Coste de tamaño | SQLCipher añade del orden de 3–4 MB por arquitectura al APK (hoy 5,7 MB). |
| Coste de memoria | El cifrado añade caché propia y CPU por página; con `setAutoCloseTimeout(2 min)` la base se reabre y se vuelve a derivar la clave con cada despertar, algo que va contra la regla de coste cero en segundo plano. |
| Riesgo | La migración «sin cifrar → cifrada» reescribe toda la base de datos real de dos móviles sin copia previa automática. Un fallo a medias es pérdida de datos. |
| Alternativa ya hecha | Copia cifrada con AES-GCM (`Backup`) y, desde 1.16.0, copia automática cifrada en carpeta elegida. Los recibos están cifrados con AES-GCM. |

## Si se hace
1. Clave de 256 bits generada una vez y guardada cifrada con `AndroidKeyStore` (`SecretBox`).
2. Antes de migrar: forzar una copia (`Backup.seal`) y exigir que se haya podido leer de vuelta.
3. `sqlcipher_export` a un archivo nuevo, verificar recuento de tablas y filas, y solo entonces sustituir el original.
4. Medir APK y RAM en segundo plano antes de publicar.

# Copias cifradas y releases firmadas

## Formatos de copia

| | `PGBK` 1 (copia manual y automática con contraseña) | `PGBK` 2 (automática con clave de recuperación) |
|---|---|---|
| Clave | PBKDF2-HMAC-SHA256 (210.000) de la contraseña | HKDF-SHA256 sobre X25519 + ML-KEM-768 |
| Cifrado | AES-256-GCM, cabecera autenticada | AES-256-GCM, cabecera autenticada |
| Qué guarda el móvil | la contraseña, en `SecretBox` | solo la clave pública (1216 B) |
| Con qué se abre | la contraseña | el archivo `.piggykey` y su contraseña |
| ¿Prueba quién la escribió? | sí, quien sabe la contraseña | **no** |

Formato 2 (big-endian): `"PGBK"` 4 · formato `02` 1 · algoritmo `01` 1 · id de clave 8 · clave X25519 efímera 32 · `ct` ML-KEM 1088 · IV 12 · datos y tag. Todo lo anterior a los datos es AAD.
`IKM = ss_x25519 ‖ ss_mlkem ‖ pk_efímera ‖ pk_destino ‖ ct`, salt vacío, `info = "piggybank-pgbk-v2-x25519-mlkem768"`.

Archivo de recuperación: `"PGRK"` · formato · algoritmo · salt 16 · iteraciones 4 (600.000) · IV 12 · claves privadas (X25519 32 + semilla ML-KEM 64) cifradas con AES-256-GCM.

## Análisis frente a amenazas cuánticas

- **AES-256-GCM y SHA-256:** el algoritmo de Grover reduce, como mucho, a la mitad los bits de una búsqueda; quedan al menos 128 frente a una clave de 256 bits o una preimagen de SHA-256.
- **`PGBK` 1:** no usa criptografía asimétrica, así que el algoritmo de Shor no le afecta. Su límite real es **la contraseña**: una corta o común se adivina mucho antes que la clave AES, con o sin ordenador cuántico.
- **Dónde hay asimetría:** solo en la copia automática por clave pública y en la firma de las releases. Ahí Shor rompería X25519 o RSA, y por eso se usan ML-KEM-768 (FIPS 203), en híbrido con X25519, y ML-DSA-65 (FIPS 204).
- El híbrido aguanta mientras aguante uno de los dos: X25519 frente a un fallo en ML-KEM, ML-KEM frente a un ordenador cuántico que guarde hoy las copias para abrirlas dentro de años.

## Límites

- Quien tenga la clave pública (por ejemplo, el propio móvil) puede **fabricar** una copia `PGBK` 2 válida. Antes de restaurar se muestra lo que contiene y se pide confirmación.
- Sin el `.piggykey` y su contraseña, las copias `PGBK` 2 no se pueden recuperar.
- La rotación de 4 copias acaba borrando las automáticas antiguas, también las de formato 1.
- Quien tenga el móvil desbloqueado ve los datos de la app: `PGBK` 2 protege los archivos de la carpeta, no la base de datos.

## Releases firmadas

`piggybank.json` lleva `sigAlg: "ML-DSA-65"` y `sig`. Se firma, con contexto `piggybank-ota-v1`: longitud y `applicationId`, `versionCode` (4 B), longitud y `versionName`, y el SHA-256 del APK (32 B). La app lo comprueba con la clave pública que lleva dentro **antes de descargar**, y después sigue exigiendo el mismo hash, paquete, versión y certificado.

- Las apps anteriores a la 1.18.0 ignoran la firma. Desde la 1.18.0 un manifiesto sin firma se rechaza, sin modo de compatibilidad.
- La semilla de firma (32 B) vive en `~/.piggybank/ota-mldsa65.seed`, fuera de git. Haz una copia fuera del PC: si se pierde, la siguiente versión habrá que instalarla a mano.
- Protege las actualizaciones que hace la app. Android sigue instalando APKs por su firma RSA.
