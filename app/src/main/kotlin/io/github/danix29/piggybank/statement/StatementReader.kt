package io.github.danix29.piggybank.statement

import android.content.Context
import android.net.Uri
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.text.PDFTextStripper
import io.github.danix29.piggybank.core.Statement
import io.github.danix29.piggybank.core.StatementParser
import io.github.danix29.piggybank.update.readLimited
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** [message] is written for the user. */
class UnreadableStatement(message: String) : Exception(message)

/** Opens the file chosen by the user. Everything happens on the phone and the file is not kept. */
object StatementReader {
    private const val MAX_BYTES = 10L * 1024 * 1024
    private const val MAX_PAGES = 200

    fun read(context: Context, uri: Uri): Statement {
        val bytes = try {
            context.contentResolver.openInputStream(uri)?.use { it.readLimited(MAX_BYTES) } ?: throw IOException()
        } catch (_: IOException) {
            throw UnreadableStatement("No se ha podido abrir el archivo, o pesa más de 10 MB.")
        }
        return read(context, bytes)
    }

    fun read(context: Context, bytes: ByteArray): Statement {
        val statement = when {
            bytes.startsWith("%PDF") -> StatementParser.fromLines(pdfLines(context, bytes))
            bytes.startsWith("PK") || bytes.startsWith("\u00D0\u00CF") -> throw UnreadableStatement("Es un Excel. Guárdalo como CSV o descarga el extracto en PDF.")
            else -> StatementParser.fromCsv(text(bytes))
        }
        return statement ?: throw UnreadableStatement("No encuentro movimientos en este archivo.")
    }

    private fun ByteArray.startsWith(mark: String) = size >= mark.length && mark.indices.all { this[it] == mark[it].code.toByte() }

    private fun pdfLines(context: Context, bytes: ByteArray): List<String> = try {
        PDFBoxResourceLoader.init(context.applicationContext)
        PDDocument.load(bytes, "", null, null, MemoryUsageSetting.setupMainMemoryOnly()).use { document ->
            if (document.numberOfPages > MAX_PAGES) throw UnreadableStatement("El PDF tiene demasiadas páginas. Descarga un periodo más corto.")
            // By position: many banks draw the columns in another order.
            PDFTextStripper().apply { sortByPosition = true }.getText(document).lines()
        }
    } catch (_: InvalidPasswordException) {
        throw UnreadableStatement("El PDF tiene contraseña. Guarda una copia sin ella.")
    } catch (e: UnreadableStatement) {
        throw e
    } catch (_: Exception) {
        throw UnreadableStatement("No se ha podido leer el PDF.")
    } catch (_: LinkageError) {
        // The libraries for encrypted files are not part of the app.
        throw UnreadableStatement("El PDF está protegido. Guarda una copia sin protección.")
    }

    /** Spanish banks still export in the old Windows encoding. */
    private fun text(bytes: ByteArray): String = try {
        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
    } catch (_: CharacterCodingException) {
        String(bytes, Charset.forName("windows-1252"))
    }
}
