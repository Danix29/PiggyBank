package io.github.danix29.piggybank.tools

import io.github.danix29.piggybank.core.OTA_PUBLIC_KEYS
import io.github.danix29.piggybank.core.OtaSignature
import java.io.File
import java.security.SecureRandom
import java.util.Base64
import kotlin.system.exitProcess

private const val USAGE = "Uso: keygen <semilla> | sign <semilla> <applicationId> <versionCode> <versionName> <sha256> <salida>"

/** Release signing on the PC. The seed never leaves the user's folder and is never printed. */
fun main(args: Array<String>) {
    try {
        when (args.firstOrNull()) {
            "keygen" -> keygen(File(args[1]))
            "sign" -> sign(File(args[1]), args[2], args[3].toInt(), args[4], args[5], File(args[6]))
            else -> error(USAGE)
        }
    } catch (e: Exception) {
        System.err.println(e.message ?: USAGE)
        exitProcess(1)
    }
}

private fun keygen(file: File) {
    check(!file.exists()) { "La semilla ya existe: $file" }
    val seed = ByteArray(OtaSignature.SEED_SIZE).also(SecureRandom()::nextBytes)
    file.absoluteFile.parentFile.mkdirs()
    file.writeBytes(seed)
    println(Base64.getEncoder().encodeToString(OtaSignature.publicKey(seed)))
}

/** Verifies with the keys inside the app before writing: a release the phones would refuse is never published. */
private fun sign(file: File, applicationId: String, versionCode: Int, versionName: String, sha256: String, out: File) {
    check(file.isFile) { "Falta la semilla de firma: $file" }
    val message = OtaSignature.message(applicationId, versionCode, versionName, sha256)
    val signature = OtaSignature.sign(file.readBytes(), message)
    check(OtaSignature.verify(OTA_PUBLIC_KEYS, message, signature)) { "La semilla no corresponde a ninguna clave pública de la app." }
    out.writeText(Base64.getEncoder().encodeToString(signature))
}
