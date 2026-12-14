package io.github.danix29.piggybank.backup

import io.github.danix29.piggybank.data.Snapshot
import java.time.LocalDate

/** What a copy holds, shown before restoring or merging it. */
data class BackupPreview(val movements: Int, val accounts: Int, val assets: Int)

fun Snapshot.preview() = BackupPreview(movements.size, accounts.count { a -> movements.any { it.accountId == a.id } || a.openingMinor != null }, assets.size)

/** The rules of the copies made by the app itself, apart from the files so they can be tested. */
object AutoBackupPlan {
    const val KEEP = 4
    const val EVERY_DAYS = 7L
    const val REMINDER_DAYS = 30L
    private const val DAY = 86_400_000L
    private val namePattern = Regex("""PiggyBank auto \d{4}-\d{2}-\d{2}\.${Backup.EXTENSION}""")

    fun due(now: Long, last: Long): Boolean = now < last || now - last >= EVERY_DAYS * DAY

    /** A soft reminder, only when there is something to lose. */
    fun reminderDue(now: Long, last: Long, hasData: Boolean): Boolean = hasData && (now < last || now - last >= REMINDER_DAYS * DAY)

    fun nameFor(day: LocalDate) = "PiggyBank auto $day.${Backup.EXTENSION}"

    /** The oldest of the app's own copies beyond [keep]. Files with any other name are never touched. */
    fun toDelete(names: List<String>, keep: Int = KEEP): List<String> = names.filter { namePattern.matches(it) }.sorted().dropLast(keep)
}
