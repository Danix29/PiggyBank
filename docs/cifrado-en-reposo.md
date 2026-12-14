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
