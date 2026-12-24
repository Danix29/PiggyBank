package io.github.danix29.piggybank

import io.github.danix29.piggybank.alerts.millisUntilNextCheck
import io.github.danix29.piggybank.alerts.planAlerts
import io.github.danix29.piggybank.core.Category
import io.github.danix29.piggybank.core.Frequency
import io.github.danix29.piggybank.core.Kind
import io.github.danix29.piggybank.core.summarize
import io.github.danix29.piggybank.data.AccountEntity
import io.github.danix29.piggybank.data.BudgetEntity
import io.github.danix29.piggybank.data.MovementEntity
import io.github.danix29.piggybank.data.RecurringEntity
import io.github.danix29.piggybank.data.balances
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime

class AlertPlannerTest {
    private val zone = ZoneId.of("Europe/Madrid")
    private val today = LocalDate.of(2026, 12, 13)
    private val account = AccountEntity("b100", "B100", openingMinor = 1_000)
    private val gym = RecurringEntity(7, "Gimnasio", 3_000, "b100", Category.OTHER, Frequency.MONTHLY, 15, today.plusDays(2).toEpochDay())

    private fun spent(minor: Long) = MovementEntity(
        1, "u", -minor, concept = "X", kind = Kind.CARD, accountId = null, category = Category.FOOD,
        at = today.atTime(10, 0).atZone(zone).toInstant().toEpochMilli(),
    )

    private fun plan(
        accounts: List<AccountEntity> = emptyList(), movements: List<MovementEntity> = emptyList(),
        budgets: List<BudgetEntity> = emptyList(), recurring: List<RecurringEntity> = emptyList(), on: LocalDate = today,
    ) = planAlerts(
        accounts, balances(accounts, movements), summarize(movements.map { it.line(zone) }, YearMonth.from(on)).byCategory, budgets, recurring, on, 3,
    )

    @Test fun `alerts that carry amounts show them even in discreet mode`() {
        Discreet.on = true
        try {
            val alert = plan(listOf(account), recurring = listOf(gym)).single()
            assertTrue(alert.text, "20,00" in alert.text && Discreet.MASK !in alert.text)
        } finally {
            Discreet.on = false
        }
    }

    @Test fun `shortfall tells the amount and the account`() {
        val alert = plan(listOf(account), recurring = listOf(gym)).single()
        assertEquals("shortfall:7:2026-12-15:advance", alert.key)
        assertTrue(alert.text, "20,00" in alert.text && "B100" in alert.text)
    }

    @Test fun `it is repeated on the day of the charge`() =
        assertEquals("shortfall:7:2026-12-15:today", plan(listOf(account), recurring = listOf(gym), on = today.plusDays(2)).single().key)

    @Test fun `unknown balance gives no alert`() =
        assertTrue(plan(listOf(account.copy(openingMinor = null)), recurring = listOf(gym)).isEmpty())

    @Test fun `budget warns at each level once`() {
        val budget = listOf(BudgetEntity(Category.FOOD, 10_000))
        assertTrue(plan(movements = listOf(spent(7_999)), budgets = budget).isEmpty())
        assertEquals("budget:FOOD:2026-12:WARNING", plan(movements = listOf(spent(8_000)), budgets = budget).single().key)
        assertEquals("budget:FOOD:2026-12:EXCEEDED", plan(movements = listOf(spent(12_000)), budgets = budget).single().key)
    }

    @Test fun `next check is the following nine in the morning`() {
        fun wait(d: ZonedDateTime) = Duration.ofMillis(millisUntilNextCheck(d))
        assertEquals(Duration.ofHours(1), wait(today.atTime(8, 0).atZone(zone)))
        assertEquals(Duration.ofHours(24), wait(today.atTime(9, 0).atZone(zone)))
    }

    @Test fun `next check respects the clock change`() {
        val beforeSpring = LocalDate.of(2026, 3, 28).atTime(9, 0).atZone(zone)
        assertEquals(Duration.ofHours(23), Duration.ofMillis(millisUntilNextCheck(beforeSpring)))
    }

    @Test fun `alerts can leave the amounts out`() {
        val budget = listOf(BudgetEntity(Category.FOOD, 10_000))
        val args = { show: Boolean ->
            val both = plan(listOf(account), listOf(spent(12_000)), budget, listOf(gym))
            both
        }
        val hidden = planAlerts(
            listOf(account), balances(listOf(account), listOf(spent(12_000))), mapOf(Category.FOOD to 12_000L), budget, listOf(gym), today, 3, showAmounts = false,
        )
        assertEquals(2, hidden.size)
        hidden.forEach { assertTrue(it.text, !Regex("\\d+,\\d{2}|€").containsMatchIn(it.text)) }
        assertTrue(args(true).all { Regex("\\d+,\\d{2}").containsMatchIn(it.text) })
    }
}
