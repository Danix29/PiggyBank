package io.github.danix29.piggybank.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Made-up statements. The security and account numbers are built here, they belong to nobody. */
class Phase6StatementTest {
    private val isin = "XS12345678".let { it + "0" }.take(11).let { it + isinCheckDigit(it) }

    @Test fun `isin check digit accepts valid and rejects invalid`() {
        assertTrue(isIsin(isin))
        assertFalse(isIsin(isin.dropLast(1) + ((isin.last() - '0' + 1) % 10)))
        assertFalse(isIsin("TRANSFER2026"))
        assertFalse(isIsin("short"))
    }

    @Test fun `csv of a broker gives isin units fees and taxes`() {
        val csv = """
            date;type;name;symbol;shares;amount;fee;tax;currency
            2026-03-02;BUY;Fondo Ejemplo;$isin;12,5;-1000,00;1,00;0,50;EUR
            2026-03-10;SELL;Fondo Ejemplo;$isin;2,5;200,00;0,00;0,00;EUR
        """.trimIndent()
        val s = StatementParser.fromCsv(csv)!!
        assertEquals("trade-republic", s.profile)
        assertEquals(-100_150L, s.rows[0].amountMinor)
        assertEquals(12.5, s.rows[0].units!!, 0.0001)
        assertEquals(isin, s.rows[0].isin)
        assertEquals(10.0, s.positions.getValue(isin), 0.0001)
    }

    @Test fun `revolut csv is recognised and foreign rows skipped`() {
        val csv = """
            Type,Product,Started Date,Completed Date,Description,Amount,Fee,Currency,State,Balance
            CARD_PAYMENT,Current,2026-05-01 10:00:00,2026-05-02 10:00:00,Cafe,-3.00,0.00,EUR,COMPLETED,97.00
            CARD_PAYMENT,Current,2026-05-03 10:00:00,2026-05-04 10:00:00,Hotel,-50.00,0.00,USD,COMPLETED,47.00
        """.trimIndent()
        val s = StatementParser.fromCsv(csv)!!
        assertEquals("revolut", s.profile)
        assertEquals(1, s.rows.size)
        assertEquals(1, s.skipped)
    }

    @Test fun `pdf concept wrapped over several lines is joined`() {
        val lines = """
            Fecha operación Operación Importe Saldo
            13 dic 2026 Compra internet en Libreria Muy Larga De
            Nombre Eterno, Madrid -12,00€ 988,00€
            12 dic 2026 Bizum De Ana Concepto Cena 20,00€ 1.000,00€
        """.trimIndent().lines()
        val s = StatementParser.fromLines(lines)!!
        assertEquals(2, s.rows.size)
        assertEquals(-1_200L, s.rows.last().amountMinor)
        assertTrue(s.consistent)
    }

    @Test fun `pdf rows read the isin and units of a broker`() {
        val lines = listOf("02/03/2026 Compra $isin 3,25 participaciones -325,00 € 1.000,00 €")
        val s = StatementParser.fromLines(lines)!!
        assertEquals(isin, s.rows.single().isin)
        assertEquals(3.25, s.rows.single().units!!, 0.0001)
    }

    @Test fun `account tail comes from the iban of the header`() {
        val lines = listOf("Cuenta ES91 2100 0418 4502 0005 1332", "02/03/2026 Compra Tienda -5,00 € 95,00 €")
        assertEquals("1332", StatementParser.fromLines(lines)!!.accountTail)
        assertNull(StatementParser.ibanTail("sin cuenta"))
    }

    private fun xlsx(sheet: String, shared: String? = null): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            fun add(name: String, body: String) { zip.putNextEntry(ZipEntry(name)); zip.write(body.toByteArray()); zip.closeEntry() }
            add("xl/worksheets/sheet1.xml", sheet)
            shared?.let { add("xl/sharedStrings.xml", it) }
        }
        return out.toByteArray()
    }

    @Test fun `xlsx statement becomes a csv the parser reads`() {
        val shared = """<sst><si><t>Fecha</t></si><si><t>Concepto</t></si><si><t>Importe</t></si><si><t>Tienda &amp; Co</t></si></sst>"""
        val sheet = """<worksheet><sheetData>
            <row r="1"><c r="A1" t="s"><v>0</v></c><c r="B1" t="s"><v>1</v></c><c r="C1" t="s"><v>2</v></c></row>
            <row r="2"><c r="A2"><v>46113</v></c><c r="B2" t="s"><v>3</v></c><c r="C2"><v>-7.5</v></c></row>
        </sheetData></worksheet>"""
        val csv = Xlsx.toCsv(xlsx(sheet, shared))!!
        val s = StatementParser.fromCsv(csv)!!
        assertEquals(LocalDate.of(2026, 4, 1), s.rows.single().date)
        assertEquals(-750L, s.rows.single().amountMinor)
        assertEquals("Tienda & Co", s.rows.single().concept)
    }

    @Test fun `not an xlsx gives null`() {
        assertNull(Xlsx.toCsv("PK nothing".toByteArray()))
        assertNotNull(Xlsx.toCsv(xlsx("<worksheet><sheetData><row r=\"1\"><c r=\"A1\" t=\"inlineStr\"><is><t>x</t></is></c></row></sheetData></worksheet>")))
        assertFalse(Xlsx.isXlsx("%PDF".toByteArray()))
    }
}
