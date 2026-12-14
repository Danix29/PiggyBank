package io.github.danix29.piggybank.sync

import androidx.room.withTransaction
import io.github.danix29.piggybank.data.MovementEntity
import io.github.danix29.piggybank.data.OutboxEntity
import io.github.danix29.piggybank.data.PiggyDatabase
import kotlinx.serialization.Serializable
import java.time.ZoneId

/** Everything that leaves the phone about a movement. The original notice is never part of it. */
@Serializable
data class Change(
    val uid: String,
    val changedAt: Long,
    val deleted: Boolean,
    val date: String = "1970-01-01",
    val concept: String = "",
    val category: String = "",
    val type: String = "",
    val amountMinor: Long = 0,
    val account: String = "",
    val internal: Boolean = false,
    val note: String = "",
)

private const val BATCH = 200
private const val MAX_TEXT = 300

/**
 * Sends the queue in batches and clears each one only after [send] returns.
 * A movement changed meanwhile keeps its newer entry, so it goes out again.
 */
suspend fun sendPending(db: PiggyDatabase, zone: ZoneId, send: suspend (List<Change>) -> Unit): Boolean {
    val dao = db.dao()
    val accounts = dao.accounts().associate { it.id to it.label }
    while (true) {
        val batch = dao.outbox(BATCH)
        if (batch.isEmpty()) return true
        val movements = dao.movementsByUid(batch.map { it.uid }).associateBy { it.uid }
        send(batch.map { it.toChange(movements[it.uid], accounts, zone) })
        db.withTransaction { batch.forEach { dao.clearOutbox(it.uid, it.changedAt) } }
    }
}

private fun OutboxEntity.toChange(movement: MovementEntity?, accounts: Map<String, String>, zone: ZoneId): Change {
    if (deleted || movement == null) return Change(uid, changedAt, deleted = true)
    return Change(
        uid = uid, changedAt = changedAt, deleted = false, date = movement.date(zone).toString(),
        concept = movement.concept.take(MAX_TEXT), category = movement.category.label,
        // Same rule as the summary: a refund reduces expenses instead of adding income.
        type = if (movement.amountMinor < 0 || movement.refund) "Gasto" else "Ingreso",
        amountMinor = movement.amountMinor, account = accounts[movement.accountId].orEmpty(), internal = movement.internal,
        note = movement.note.take(MAX_TEXT),
    )
}
