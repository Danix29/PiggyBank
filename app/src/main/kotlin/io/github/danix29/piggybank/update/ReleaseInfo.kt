package io.github.danix29.piggybank.update

import io.github.danix29.piggybank.core.OtaSignature
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Base64

const val REPOSITORY = "https://github.com/Danix29/PiggyBank"
const val RELEASE_INFO_URL = "$REPOSITORY/releases/latest/download/piggybank.json"

/** Where an update may come from, also after redirects: GitHub and the servers it hands its files to. */
fun isTrustedUpdateHost(host: String): Boolean = host == "github.com" || host == "api.github.com" || host.endsWith(".githubusercontent.com")

const val RELEASE_LIST_URL = "https://api.github.com/repos/Danix29/PiggyBank/releases?per_page=5"

@Serializable
private data class ListedRelease(@kotlinx.serialization.SerialName("tag_name") val tag: String, val draft: Boolean = false)

/** The newest published release, tests included. Null unless its tag looks like one of ours. */
fun newestTag(listing: String): String? = runCatching { Json { ignoreUnknownKeys = true }.decodeFromString<List<ListedRelease>>(listing) }
    .getOrNull()?.firstOrNull { !it.draft }?.tag?.takeIf { tagPattern.matches(it) }

@Serializable
data class ReleaseInfo(val versionCode: Int, val versionName: String, val sha256: String, val sigAlg: String? = null, val sig: String? = null) {
    /** True when one of [keys] signed this very release of [applicationId]. Releases without a signature are refused. */
    fun isSignedFor(applicationId: String, keys: List<ByteArray>): Boolean {
        if (sigAlg != OtaSignature.ALGORITHM || sig == null || !hashPattern.matches(sha256)) return false
        val signature = runCatching { Base64.getDecoder().decode(sig) }.getOrNull() ?: return false
        return OtaSignature.verify(keys, OtaSignature.message(applicationId, versionCode, versionName, sha256), signature)
    }

    /** Built here, never read from the file, so the file cannot point anywhere else. */
    val apkUrl: String get() = "$REPOSITORY/releases/download/v$versionName/piggybank.apk"
}

private val json = Json { ignoreUnknownKeys = true }
private val tagPattern = Regex("""v\d+\.\d+\.\d+""")
private val versionPattern = Regex("""\d+\.\d+\.\d+""")
private val hashPattern = Regex("[0-9a-f]{64}")

/** Returns the release only when it is valid and newer than [currentCode]. */
fun parseRelease(text: String, currentCode: Int): ReleaseInfo? =
    runCatching { json.decodeFromString<ReleaseInfo>(text) }.getOrNull()?.takeIf {
        it.versionCode > currentCode && versionPattern.matches(it.versionName) && hashPattern.matches(it.sha256)
    }

/** Never writes more than [limit] bytes, whatever the server sends. */
fun InputStream.copyLimited(out: OutputStream, limit: Long) {
    val buffer = ByteArray(64 * 1024)
    var total = 0L
    while (true) {
        val read = read(buffer)
        if (read < 0) return
        total += read
        if (total > limit) throw IOException("too big")
        out.write(buffer, 0, read)
    }
}

fun InputStream.readLimited(limit: Long): ByteArray = ByteArrayOutputStream().also { copyLimited(it, limit) }.toByteArray()

fun sha256(input: InputStream): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    while (true) {
        val read = input.read(buffer)
        if (read < 0) break
        digest.update(buffer, 0, read)
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}
