package io.github.danix29.piggybank.core

/** The words people use for each section of the settings, so the search finds "excel" or "contraseña" and not only the titles. */
object SettingsIndex {
    private val keywords = mapOf(
        "Para empezar" to "permisos avisos notificaciones configurar",
        "Pantalla de inicio" to "bloques ordenar ocultar portada resumen",
        "Tema" to "oscuro claro negro amoled color aspecto",
        "Apps que escucho" to "bancos wallet google samsung notificaciones leer lector",
        "Cuentas y saldos" to "banco saldo efectivo tarjeta cuenta añadir",
        "Inversiones" to "fondos acciones bolsa etf cripto plan pensiones cotizaciones",
        "Alertas de saldo" to "aviso recibo cobro días antelación descubierto",
        "Seguridad" to "bloqueo huella pin privacidad capturas recientes importes",
        "Categorías" to "crear fusionar propias etiquetas",
        "Reglas y comercios" to "aprendido nombres comercio reglas automático",
        "Avisos no usados" to "sin reconocer ignorados notificaciones",
        "Estado de la app" to "permisos datos limpieza borrar todo reiniciar",
        "Actualizaciones" to "versión nueva descargar instalar canal pruebas",
        "Sincronización" to "excel google hoja sheet pc escritorio qr clave emparejar",
        "Datos del PC" to "excel libro hoja inversiones escritorio",
        "Copia de seguridad" to "backup cifrada contraseña restaurar carpeta automática exportar",
        "Exportar" to "csv informe pdf mensual compartir",
        "Extractos del banco" to "pdf csv xlsx importar movimientos archivo",
    )

    val titles: Set<String> get() = keywords.keys

    fun keywordsOf(title: String): String = keywords[title].orEmpty()

    /** Whether any section answers to [query]. An empty one always does. */
    fun matchesAny(query: String): Boolean = query.isBlank() || keywords.any { (title, words) -> matchesSearch(query, title, words) }
}
