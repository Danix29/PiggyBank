package io.github.danix29.piggybank.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Made-up statements with the layout of real banks. */
class StatementTest {
    private fun lines(text: String) = StatementParser.fromLines(text.trimIndent().lines())

    private val santander = """
        Titular: Persona Ejemplo
        Saldo disponible: 90,00€(a fecha 13 dic 2026)
        Fecha operación Operación Importe Saldo
        13 dic 2026 Pago Movil En Tienda Sol 123, Villa De Ar, Tarj. :*484123 -10,00€ 1.090,00€
        F. valor: 13 dic 2026
        12 dic 2026 Compra Libros.Com, Madrid, Tarjeta 5489123412341234 , Comision 0,00 -1.400,50€ 1.100,00€
        F. valor: 12 dic 2026
        1 dic 2026 Bizum De Ana Ruiz Concepto Cena 20,50€ 2.500,50€
        30 nov 2026 Transferencia De Colegio Ejemplo, Concepto Nomina Noviembre 2.480,00€ 2.480,00€
        Documento a fecha: 13 dic 2026 Página 1 de 1
    """

    @Test fun `pdf lines give the movements from oldest to newest`() {
        val s = lines(santander)!!
        assertTrue(s.consistent)
        assertEquals(listOf(248_000L, 2_050L, -140_050L, -1_000L), s.rows.map { it.amountMinor })
        assertEquals(LocalDate.of(2026, 11, 30), s.rows.first().date)
        assertEquals(109_000L, s.lastBalance)
    }

    @Test fun `concepts are readable and say what kind they are`() {
        val rows = lines(santander)!!.rows
        assertEquals(listOf("Colegio Ejemplo - Nomina Noviembre", "Bizum de Ana Ruiz - Cena", "Libros.Com", "Tienda Sol 123"), rows.map { it.concept })
        assertEquals(listOf(Kind.TRANSFER, Kind.BIZUM, Kind.CARD, Kind.CARD), rows.map { it.kind })
        val categorizer = Categorizer(emptyMap())
        assertEquals(listOf(Category.SALARY, Category.FOOD), rows.take(2).map { categorizer.categorize(it.concept, it.kind) })
    }

    @Test fun `card and account numbers never get through`() {
        val text = """
            13/12/2026 Cargo raro 5489 1234 1234 1234 de prueba -1,00 € 5,00 €
            12/12/2026 Transferencia a ES91 2100 0418 4502 0005 1332 varios -2,00 € 6,00 €
            11/12/2026 Compra Tienda 5489123412341234 -3,00 € 8,00 €
            10/12/2026 BAR SOL TORREJON 34065226 -1,00 € 11,00 €
        """
        lines(text)!!.rows.forEach { assertFalse(it.concept, Regex("\\d{4}").containsMatchIn(it.concept)) }
    }

    @Test fun `b100 csv`() {
        val csv = "\uFEFFFecha de Operación,Fecha valor,Detalle,Concepto,Cantidad,Saldo tras operación,Divisa,Tipo de Movimiento\r\n" +
            "13/12/2026,13/12/2026,Bizum recibido,INGRESO BIZUM - regalo,60.00,83.00,EUR,Ingreso\r\n" +
            "12/12/2026,09/12/2026,Tipo de operación (TPV),\"CAFE, SOL   \\\\MADRID\\\\ES2612120011\",-4.80,23.00,EUR,Gasto\r\n"
        val s = StatementParser.fromCsv(csv.replace("\\\\", "\\"))!!
        assertTrue(s.consistent)
        assertEquals(listOf("CAFE, SOL" to -480L, "INGRESO BIZUM - regalo" to 6_000L), s.rows.map { it.concept to it.amountMinor })
        assertEquals(listOf(Kind.CARD, Kind.BIZUM), s.rows.map { it.kind })
        assertEquals(LocalDate.of(2026, 12, 12), s.rows.first().date)
    }

    @Test fun `revolut csv keeps finished payments in euros and adds the fee`() {
        val csv = """
            Type,Product,Started Date,Completed Date,Description,Amount,Fee,Currency,State,Balance
            CARD_PAYMENT,Current,2026-12-01 10:00:00,2026-12-02 08:00:00,Tienda Luna,-10.00,0.50,EUR,COMPLETED,89.50
            CARD_PAYMENT,Current,2026-12-03 10:00:00,,Tienda Luna,-99.00,0.00,EUR,REVERTED,
            CARD_PAYMENT,Current,2026-12-03 11:00:00,2026-12-03 11:00:00,London Shop,-5.00,0.00,GBP,COMPLETED,20.00
        """.trimIndent()
        val s = StatementParser.fromCsv(csv)!!
        assertEquals(listOf(-1_050L), s.rows.map { it.amountMinor })
        assertEquals(LocalDate.of(2026, 12, 2), s.rows.single().date)
        assertEquals(2, s.skipped)
    }

    @Test fun `separate columns for charges and deposits after an introduction`() {
        val csv = "Cuenta;Corriente\n;\nFecha;Concepto;Cargo;Abono;Saldo\n01-12-26;Recibo luz;50,25;;49,75\n02-12-26;Ingreso;;1.000,00;1.049,75\n"
        val s = StatementParser.fromCsv(csv)!!
        assertEquals(listOf(-5_025L, 100_000L), s.rows.map { it.amountMinor })
        assertTrue(s.consistent)
        assertEquals(104_975L, s.lastBalance)
    }

    @Test fun `missing signs are recovered from the balance`() {
        val s = lines("01/12/2026 Saldo anterior 0,00 100,00\n02/12/2026 Recibo agua 30,00 70,00\n03/12/2026 Ingreso nomina 500,00 570,00\n04/12/2026 Cajero 20,00 550,00")!!
        assertEquals(listOf(-3_000L, 50_000L, -2_000L), s.rows.map { it.amountMinor })
        assertTrue(s.consistent)
    }

    @Test fun `balances that do not add up are reported`() =
        assertFalse(lines("03/12/2026 Uno -1,00 € 9,00 €\n02/12/2026 Dos -1,00 € 50,00 €\n01/12/2026 Tres -2,00 € 70,00 €")!!.consistent)

    @Test fun `files that are not statements are refused`() {
        listOf("", "hola\nmundo", "a,b,c\n1,2,3", "{\"version\":1}").forEach { assertNull(it, StatementParser.fromCsv(it)) }
        assertNull(StatementParser.fromLines(listOf("13 dic 2026 sin importe", "12 12", "x".repeat(100_000))))
    }

    @Test(timeout = 5_000) fun `hostile lines do not hang`() {
        assertNull(StatementParser.fromLines(List(200) { "13/12/2026 " + "1.".repeat(5_000) + "a" }))
    }

    @Test(timeout = 10_000) fun `an unclosed quote does not swallow memory`() {
        val csv = "Fecha;Concepto;Importe;Saldo\n13/12/2026;Tienda;-1,00;9,00\n14/12/2026;\"" + "x;y\n".repeat(2_500_000)
        assertEquals(listOf("Tienda"), StatementParser.fromCsv(csv)!!.rows.map { it.concept })
    }

    @Test fun `giant cells and endless columns are cut`() {
        val giant = "Fecha;Concepto;Importe\n13/12/2026;\"" + "y".repeat(200_000) + "\";-1,00\n"
        assertEquals(120, StatementParser.fromCsv(giant)!!.rows.single().concept.length)
        val wide = "Fecha;Concepto;Importe" + ";x".repeat(5_000) + "\n13/12/2026;Tienda;-1,00" + ";1".repeat(5_000) + "\n"
        assertEquals(-100L, StatementParser.fromCsv(wide)!!.rows.single().amountMinor)
    }
}
