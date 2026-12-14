package io.github.danix29.piggybank.sync

import androidx.room.withTransaction
import io.github.danix29.piggybank.core.AssetName
import io.github.danix29.piggybank.core.AssetRule
import io.github.danix29.piggybank.core.AssetType
import io.github.danix29.piggybank.core.Categorizer
import io.github.danix29.piggybank.core.Category
import io.github.danix29.piggybank.core.Frequency
import io.github.danix29.piggybank.core.Kind
import io.github.danix29.piggybank.core.isIsin
import io.github.danix29.piggybank.core.isSameShop
import io.github.danix29.piggybank.core.matchAsset
import io.github.danix29.piggybank.core.merchantKey
import io.github.danix29.piggybank.core.ruleKey
import io.github.danix29.piggybank.data.AccountEntity
import io.github.danix29.piggybank.data.AssetDraft
import io.github.danix29.piggybank.data.AssetEntity
import io.github.danix29.piggybank.data.AssetRuleEntity
import io.github.danix29.piggybank.data.Ledger
import io.github.danix29.piggybank.data.MovementEntity
import io.github.danix29.piggybank.data.PiggyDatabase
import io.github.danix29.piggybank.data.RecurringEntity
import io.github.danix29.piggybank.data.RuleEntity
import io.github.danix29.piggybank.invest.QuoteParser
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.abs

@Serializable
data class ImportedMovement(
    val uid: String,
    val date: String,
    val concept: String,
    /** Left out when nobody has reviewed it: the app decides, as it does with a notice. */
    val category: String? = null,
    val kind: Kind,
    val amountMinor: Long,
    val accountId: String,
)

@Serializable
data class ImportedAccount(val id: String, val label: String, val openingMinor: Long, val openingAt: Long)

@Serializable
data class ImportedRecurring(
    val name: String,
    val amountMinor: Long,
    val accountId: String,
    val category: String,
    val frequency: Frequency,
    val nextDue: String,
)

/** Null figures are unknown, and the app works them out from the contributions. */
@Serializable
data class ImportedAsset(
    val name: String,
    val type: AssetType,
    val accountId: String? = null,
    val isin: String? = null,
    val symbol: String? = null,
    val units: Double? = null,
    val unitsExact: Boolean = false,
    val investedMinor: Long? = null,
    val manualValueMinor: Long? = null,
    /** Names the contributions arrive with. */
    val keywords: List<String> = emptyList(),
    /** Account the contributions are paid from, when it is not [accountId]. */
    val paidFrom: String? = null,
    /** The balance of [accountId] was this investment, so it stops counting on its own. */
    val replacesBalance: Boolean = false,
    /** What is left in that account without investing, when [replacesBalance]. */
    val cashLeftMinor: Long? = null,
) {
    internal fun isValid(): Boolean = name.isNotBlank() && name.length <= MAX_NAME && (isin == null || isIsin(isin)) &&
        (symbol == null || QuoteParser.isSymbol(symbol) || (symbol.startsWith("FT:") && isIsin(symbol.removePrefix("FT:")))) &&
        (units == null || (units.isFinite() && units >= 0)) && (investedMinor ?: 0) >= 0 && (manualValueMinor ?: 0) >= 0 &&
        keywords.all { merchantKey(it).isNotEmpty() }

    private companion object {
        const val MAX_NAME = 80
    }
}

@Serializable
data class BridgeAddress(val url: String, val secret: String)

/** Prepared on the PC and copied to the private folder of the app over USB. */
@Serializable
data class ImportFile(
    val version: Int,
    val movements: List<ImportedMovement> = emptyList(),
    val recurring: List<ImportedRecurring> = emptyList(),
    val accounts: List<ImportedAccount> = emptyList(),
    val assets: List<ImportedAsset> = emptyList(),
    val bridge: BridgeAddress? = null,
    /** The PC has reviewed the categories: they replace the ones of movements already imported. */
    val replaceCategories: Boolean = false,
    /** Assets already on the phone take the figures of the file instead of being left alone. */
    val updateAssets: Boolean = false,
) {
    companion object {
        const val NAME = "piggybank-import.json"
        const val MAX_BYTES = 10L * 1024 * 1024
        private const val MAX_AGE = 24 * 3_600_000L

        /** A file left behind for more than a day is forgotten. It holds personal data and should not wait on the phone. */
        fun isStale(file: File, now: Long): Boolean = now - file.lastModified() > MAX_AGE
        private val json = Json { ignoreUnknownKeys = true }
        private val uidPattern = Regex("[A-Za-z0-9][A-Za-z0-9-]{0,63}")

        /** The size goes first: the folder is shared storage and anything could be there. */
        fun read(file: File): ImportFile? =
            if (file.length() > MAX_BYTES) null else runCatching { file.readText() }.getOrNull()?.let(::parse)

        /** Returns null unless every row can be used: half an import would be worse than none. */
        fun parse(text: String): ImportFile? = runCatching {
            json.decodeFromString<ImportFile>(text).also { file ->
                require(file.version == 1)
                file.movements.forEach { require(uidPattern.matches(it.uid)); LocalDate.parse(it.date); require(it.category == null || categoryOf(it.category) != null) }
                file.recurring.forEach { LocalDate.parse(it.nextDue); requireNotNull(categoryOf(it.category)); require(it.amountMinor > 0) }
                require(file.assets.all { it.isValid() })
                require(file.movements.isNotEmpty() || file.recurring.isNotEmpty() || file.accounts.isNotEmpty() || file.assets.isNotEmpty() || file.bridge != null)
                require(file.bridge == null || (isBridgeUrl(file.bridge.url) && file.bridge.secret.isNotBlank()))
            }
        }.getOrNull()
    }
}

private fun categoryOf(label: String) = Category.entries.find { it.label == label }

/** Stands for the asset that is being created while looking for its contributions. */
private const val NEW = -1L

private class Captured(val movement: MovementEntity, val day: LocalDate) {
    fun daysTo(other: LocalDate) = abs(ChronoUnit.DAYS.between(day, other))
}

private val generic = setOf(Category.OTHER, Category.BIZUM, Category.TRANSFER)

class Importer(private val db: PiggyDatabase, private val ledger: Ledger, private val zone: ZoneId = ZoneId.systemDefault()) {
    private val dao = db.dao()

    /** Returns how many movements are new. Running the same file again adds nothing. */
    suspend fun run(file: ImportFile): Int {
        val added = db.withTransaction {
            file.accounts.forEach { dao.putAccount(AccountEntity(it.id, it.label, it.openingMinor, it.openingAt)) }
            learn(file.movements, file.replaceCategories)
            if (file.replaceCategories) replaceCategories(file.movements)
            addRecurring(file.recurring)
            addMovements(file.movements).also { addAssets(file.assets, file.updateAssets) }
        }
        ledger.changed()
        return added
    }

    private suspend fun addMovements(incoming: List<ImportedMovement>): Int {
        val present = dao.movements()
        val known = present.mapTo(mutableSetOf()) { it.uid }
        val captured = present.filter { !it.imported && !it.pending }.mapTo(mutableListOf()) { Captured(it, it.date(zone)) }
        val new = mutableListOf<MovementEntity>()
        val categorizer = Categorizer(dao.rules().associate { it.merchantKey to it.category })
        incoming.filter { it.uid !in known }.forEach { item ->
            val day = LocalDate.parse(item.date)
            val twin = captured.filter {
                it.movement.accountId == item.accountId && it.movement.amountMinor == item.amountMinor && it.daysTo(day) <= 3
            }.minByOrNull { it.daysTo(day) }
            if (twin != null) {
                captured -= twin
                ledger.adopt(twin.movement.id, item.uid)
            } else {
                new += item.toEntity(day, categorizer)
            }
        }
        dao.addMovements(new)
        return new.size
    }

    /** The ones the user already has stay as they are: their figures may have changed on the phone since then. */
    private suspend fun addAssets(incoming: List<ImportedAsset>, update: Boolean) {
        incoming.forEach { item ->
            val known = dao.assets().find { it.accountId == item.accountId && ((item.isin != null && it.isin == item.isin) || it.name == item.name.trim()) }
            if (known != null) {
                if (update) updateKnown(known, item)
                return@forEach
            }
            val payer = item.paidFrom ?: item.accountId
            val rules = item.keywords.map { AssetRule(payer.orEmpty(), merchantKey(it), NEW) }
            val names = listOf(AssetName(NEW, item.name, item.isin, payer))
            val contributions = dao.movements().filter {
                it.category == Category.INVESTMENT && it.assetId == null && it.transferId == null && matchAsset(it.concept, it.accountId, names, rules) == NEW
            }
            val draft = AssetDraft(
                name = item.name, type = item.type, accountId = item.accountId, isin = item.isin, symbol = item.symbol, investedMinor = item.investedMinor,
                units = item.units, unitsExact = item.unitsExact && item.units != null, manualValueMinor = item.manualValueMinor,
            )
            val id = ledger.saveAsset(null, draft, contributions.map { it.id })
            rules.forEach { dao.putAssetRule(AssetRuleEntity(it.accountId, it.merchantKey, id)) }
            if (item.replacesBalance) dao.accounts().find { it.id == item.accountId }?.let { ledger.startBalance(it, item.cashLeftMinor) }
        }
    }

    /** Only the figures the file brings change, and the same file twice changes nothing more. */
    private suspend fun updateKnown(old: AssetEntity, item: ImportedAsset) {
        val symbol = item.symbol ?: old.symbol
        ledger.saveAsset(
            old.id,
            AssetDraft(
                name = old.name, type = old.type, accountId = old.accountId, isin = old.isin ?: item.isin, symbol = symbol,
                investedMinor = item.investedMinor ?: old.investedMinor,
                units = item.units ?: old.units.takeIf { symbol != null && it > 0 }, unitsExact = if (item.units != null) item.unitsExact else !old.unitsEstimated,
                manualValueMinor = item.manualValueMinor ?: old.manualValueMinor,
            ),
        )
    }

    /** Payments the user already has stay as they are. */
    private suspend fun addRecurring(incoming: List<ImportedRecurring>) {
        val present = dao.recurring().toMutableList()
        incoming.filter { item -> present.none { it.accountId == item.accountId && isSameShop(it.name, item.name) } }.forEach { item ->
            val due = LocalDate.parse(item.nextDue)
            dao.putRecurring(
                RecurringEntity(
                    name = item.name, amountMinor = item.amountMinor, accountId = item.accountId, category = categoryOf(item.category)!!,
                    frequency = item.frequency, anchorDay = due.dayOfMonth, nextDueDay = due.toEpochDay(),
                ),
            )
        }
    }

    private fun ImportedMovement.toEntity(day: LocalDate, categorizer: Categorizer) = MovementEntity(
        uid = uid, amountMinor = amountMinor, concept = concept, kind = kind,
        at = day.atTime(12, 0).atZone(zone).toInstant().toEpochMilli(), accountId = accountId,
        category = category?.let(::categoryOf) ?: categorizer.categorize(concept, kind), categoryByUser = category != null, fixed = true, imported = true,
    )

    /** The workbook already has them, so nothing is queued for synchronization. */
    private suspend fun replaceCategories(incoming: List<ImportedMovement>) {
        val reviewed = incoming.filter { it.category != null }.associate { it.uid to categoryOf(it.category!!)!! }
        val (invested, rest) = dao.movements().filter { it.transferId == null && reviewed[it.uid].let { new -> new != null && new != it.category } }
            .map { it.copy(category = reviewed.getValue(it.uid), categoryByUser = true) }.partition { it.assetId != null }
        dao.updateMovements(rest)
        invested.forEach { ledger.put(it.copy(assetId = null)) }
    }

    /** The generic categories teach nothing: they usually mean that it was never classified. */
    private suspend fun learn(movements: List<ImportedMovement>, replace: Boolean) {
        val known = if (replace) emptySet() else dao.rules().map { it.merchantKey }.toSet()
        movements.filter { it.category != null }.groupBy({ ruleKey(it.concept, it.kind) }, { categoryOf(it.category!!)!! })
            .filterKeys { it.isNotEmpty() && it !in known }
            .forEach { (key, categories) ->
                val usual = categories.groupingBy { it }.eachCount().maxBy { it.value }.key
                if (usual !in generic) dao.putRule(RuleEntity(key, usual))
            }
    }
}
