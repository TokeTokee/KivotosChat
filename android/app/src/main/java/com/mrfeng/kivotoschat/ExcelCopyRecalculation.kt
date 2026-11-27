package com.mrfeng.kivotoschat

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.util.Locale
import org.w3c.dom.Document
import org.w3c.dom.Element
import kotlin.math.pow

private const val SHEET_NS = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
private const val REL_NS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
private val math = MathContext(15, RoundingMode.HALF_UP)
private val addressPattern = Regex("[$]?[A-Z]{1,3}[$]?[1-9][0-9]{0,6}", RegexOption.IGNORE_CASE)
private val numberPattern = Regex("(?:[0-9]+(?:[.][0-9]*)?|[.][0-9]+)(?:[Ee][+-]?[0-9]{1,3})?")
private val namePattern = Regex("[A-Za-z][A-Za-z0-9_.]*")
private val qualifierPattern = Regex("(?:'((?:[^']|'')+)'|([\\p{L}\\p{N}_.]+))!")

private fun Element.nodes(ns: String, local: String): List<Element> {
    val list = getElementsByTagNameNS(ns, local)
    return List(list.length) { list.item(it) as Element }
}
private fun Element.child(local: String) = nodes(SHEET_NS, local).firstOrNull()
private class UnsupportedFormula : RuntimeException()
private fun formulaCheck(condition: Boolean) { if (!condition) throw UnsupportedFormula() }

private data class CellPosition(val column: Int, val row: Int) {
    val address get() = excelColumn(column - 1) + row
}
private data class CellRef(val sheet: String, val position: CellPosition)
private sealed interface FormulaValue {
    data class Number(val number: BigDecimal) : FormulaValue
    data class Range(val first: CellRef, val last: CellRef) : FormulaValue
    data object Blank : FormulaValue
    data object Other : FormulaValue
}
private fun address(value: String): CellPosition {
    val raw = value.replace("$", "").uppercase(Locale.ROOT)
    val column = raw.takeWhile(Char::isLetter).fold(0) { n, ch -> n * 26 + (ch - 'A' + 1) }
    val row = raw.dropWhile(Char::isLetter).toIntOrNull() ?: throw UnsupportedFormula()
    formulaCheck(column in 1..16384 && row in 1..1048576)
    return CellPosition(column, row)
}

private class NumericExcelFormula(
    private val formula: String, private val sheet: String, private val fetch: (CellRef) -> FormulaValue
) {
    private var at = 0
    private fun spaces() { while (at < formula.length && formula[at].isWhitespace()) at++ }
    private fun take(token: Char): Boolean {
        spaces()
        if (formula.getOrNull(at) != token) return false
        at++
        return true
    }
    private fun match(pattern: Regex): MatchResult? {
        spaces()
        return pattern.matchAt(formula, at)?.also { at += it.value.length }
    }
    private fun numeric(value: FormulaValue): BigDecimal = when (value) {
        is FormulaValue.Number -> value.number
        FormulaValue.Blank -> BigDecimal.ZERO
        else -> throw UnsupportedFormula()
    }
    fun result(): BigDecimal {
        formulaCheck(formula.length <= 480 && formula.count { it == '(' } <= 24)
        val value = expression()
        spaces()
        formulaCheck(at == formula.length && value is FormulaValue.Number)
        return numeric(value)
    }
    private fun expression(): FormulaValue {
        var left = product()
        while (true) {
            val op = when { take('+') -> '+'; take('-') -> '-'; else -> return left }
            val right = numeric(product())
            left = FormulaValue.Number(if (op == '+') numeric(left).add(right, math) else numeric(left).subtract(right, math))
        }
    }
    private fun product(): FormulaValue {
        var left = power()
        while (true) {
            val op = when { take('*') -> '*'; take('/') -> '/'; else -> return left }
            val right = numeric(power())
            if (op == '/') formulaCheck(right.signum() != 0)
            left = FormulaValue.Number(if (op == '*') numeric(left).multiply(right, math) else numeric(left).divide(right, math))
        }
    }
    private fun power(): FormulaValue {
        var left = unary()
        while (take('^')) {
            val result = numeric(left).toDouble().pow(numeric(unary()).toDouble())
            formulaCheck(result.isFinite())
            left = FormulaValue.Number(BigDecimal.valueOf(result).round(math))
        }
        return left
    }
    private fun unary(): FormulaValue {
        var sign = 1
        while (true) when {
            take('-') -> sign = -sign
            take('+') -> Unit
            else -> break
        }
        var result = atom()
        if (sign < 0) result = FormulaValue.Number(numeric(result).negate(math))
        while (take('%')) result = FormulaValue.Number(numeric(result).movePointLeft(2))
        return result
    }
    private fun ref(defaultSheet: String): CellRef? {
        val start = at
        val name = match(qualifierPattern)?.let { it.groupValues[1].replace("''", "'").ifEmpty { it.groupValues[2] } }
        val cell = match(addressPattern)
        if (cell == null) { at = start; return null }
        return CellRef((name ?: defaultSheet).lowercase(Locale.ROOT), address(cell.value))
    }
    private fun atom(): FormulaValue {
        if (take('(')) return expression().also { formulaCheck(take(')')) }
        val start = at
        val name = match(namePattern)
        if (name != null && take('(')) {
            if (name.value.equals("IF", true)) return FormulaValue.Number(evaluateIf())
            val arguments = mutableListOf<FormulaValue>()
            if (!take(')')) {
                do { arguments += expression() } while (take(','))
                formulaCheck(take(')'))
            }
            return FormulaValue.Number(function(name.value.uppercase(Locale.ROOT), arguments))
        }
        at = start
        ref(sheet)?.let { first ->
            if (!take(':')) return fetch(first)
            val last = ref(first.sheet) ?: throw UnsupportedFormula()
            return FormulaValue.Range(first, last)
        }
        at = start
        val literal = match(numberPattern)?.value ?: throw UnsupportedFormula()
        return FormulaValue.Number(literal.toBigDecimal(math))
    }
    private fun evaluateIf(): BigDecimal {
        val fields = mutableListOf<String>()
        var start = at
        var depth = 0
        var quote: Char? = null
        while (at < formula.length) {
            val ch = formula[at++]
            if (quote != null) {
                if (ch == quote) {
                    if (formula.getOrNull(at) == ch) at++ else quote = null
                }
            } else when (ch.code) {
                34, 39 -> quote = ch
                40 -> depth++
                41 -> if (depth > 0) depth-- else {
                    fields += formula.substring(start, at - 1)
                    formulaCheck(fields.size == 3 && fields.none { it.isBlank() })
                    val test = NumericExcelFormula(fields[0], sheet, fetch).predicate()
                    return NumericExcelFormula(fields[if (test) 1 else 2], sheet, fetch).result()
                }
                44 -> if (depth == 0) { fields += formula.substring(start, at - 1); start = at }
            }
        }
        throw UnsupportedFormula()
    }

    private fun predicate(): Boolean {
        if (formula.trim().equals("TRUE", true)) return true
        if (formula.trim().equals("FALSE", true)) return false
        val left = numeric(expression())
        val operator = match(Regex("<=|>=|<>|=|<|>"))?.value
        if (operator == null) {
            spaces()
            formulaCheck(at == formula.length)
            return left.signum() != 0
        }
        val comparison = left.compareTo(numeric(expression()))
        spaces()
        formulaCheck(at == formula.length)
        return when (operator) {
            "=" -> comparison == 0
            "<>" -> comparison != 0
            "<" -> comparison < 0
            ">" -> comparison > 0
            "<=" -> comparison <= 0
            else -> comparison >= 0
        }
    }

    private fun function(name: String, args: List<FormulaValue>): BigDecimal {
        if (name in setOf("INT", "SQRT", "TRUNC")) {
            formulaCheck(args.size == 1)
            val value = numeric(args.single())
            return when (name) {
                "INT" -> value.setScale(0, RoundingMode.FLOOR)
                "TRUNC" -> value.setScale(0, RoundingMode.DOWN)
                else -> {
                    val result = kotlin.math.sqrt(value.toDouble())
                    formulaCheck(result.isFinite())
                    BigDecimal.valueOf(result).round(math)
                }
            }
        }
        if (name == "MOD") {
            formulaCheck(args.size == 2)
            val left = numeric(args[0])
            val right = numeric(args[1])
            formulaCheck(right.signum() != 0)
            return left.subtract(right.multiply(left.divide(right, 0, RoundingMode.FLOOR), math), math)
        }
        if (name == "ABS") {
            formulaCheck(args.size == 1)
            return numeric(args.single()).abs(math)
        }
        if (name in setOf("ROUND", "ROUNDUP", "ROUNDDOWN")) {
            formulaCheck(args.size == 2)
            val places = numeric(args[1])
            formulaCheck(places >= (-20).toBigDecimal() && places <= 20.toBigDecimal())
            val scale = places.toInt()
            return numeric(args[0]).setScale(scale, when (name) {
                "ROUNDUP" -> RoundingMode.UP
                "ROUNDDOWN" -> RoundingMode.DOWN
                else -> RoundingMode.HALF_UP
            })
        }
        formulaCheck(name in setOf("SUM", "AVERAGE", "MIN", "MAX", "COUNT", "PRODUCT", "MEDIAN"))
        val values = args.flatMap { argument ->
            if (argument !is FormulaValue.Range) listOfNotNull((argument as? FormulaValue.Number)?.number)
            else {
                val (a, b) = argument
                formulaCheck(a.sheet == b.sheet)
                val columns = minOf(a.position.column, b.position.column)..maxOf(a.position.column, b.position.column)
                val rows = minOf(a.position.row, b.position.row)..maxOf(a.position.row, b.position.row)
                formulaCheck((columns.last - columns.first + 1L) * (rows.last - rows.first + 1L) <= 20000)
                rows.flatMap { r -> columns.mapNotNull { c ->
                    (fetch(CellRef(a.sheet, CellPosition(c, r))) as? FormulaValue.Number)?.number
                } }
            }
        }
        return when (name) {
            "SUM" -> values.fold(BigDecimal.ZERO) { acc, n -> acc.add(n, math) }
            "AVERAGE" -> {
                formulaCheck(values.isNotEmpty())
                values.fold(BigDecimal.ZERO) { acc, n -> acc.add(n, math) }.divide(values.size.toBigDecimal(), math)
            }
            "PRODUCT" -> if (values.isEmpty()) BigDecimal.ZERO else values.fold(BigDecimal.ONE) { acc, n -> acc.multiply(n, math) }
            "MEDIAN" -> {
                formulaCheck(values.isNotEmpty())
                val sorted = values.sorted()
                val middle = sorted.size / 2
                if (sorted.size % 2 != 0) sorted[middle]
                else sorted[middle - 1].add(sorted[middle], math).divide(2.toBigDecimal(), math)
            }
            "MIN" -> values.minOrNull() ?: BigDecimal.ZERO
            "MAX" -> values.maxOrNull() ?: BigDecimal.ZERO
            else -> values.size.toBigDecimal()
        }
    }
}

internal data class ExcelRecalculation(val parts: Map<String, Document>, val computed: Int, val skipped: Int)

internal fun recalculateExcelCopy(readXml: (String) -> Document): ExcelRecalculation {
    val workbook = readXml("xl/workbook.xml")
    val relationships = readXml("xl/_rels/workbook.xml.rels").documentElement.nodes("*", "Relationship")
        .associateBy { it.getAttribute("Id") }
    val sheets = workbook.documentElement.nodes(SHEET_NS, "sheet").mapNotNull { row ->
        val rel = relationships[row.getAttributeNS(REL_NS, "id")] ?: error("工作表链接缺失。")
        if (rel.getAttribute("TargetMode") == "External" || !rel.getAttribute("Type").endsWith("/worksheet")) return@mapNotNull null
        val raw = rel.getAttribute("Target")
        val part = if (raw.startsWith("/xl/")) raw.drop(1) else "xl/$raw"
        require(Regex("xl/worksheets/[A-Za-z0-9_-]+[.]xml").matches(part)) { "工作表路径不支持。" }
        Triple(row.getAttribute("name").lowercase(Locale.ROOT), part, readXml(part))
    }
    val cells = sheets.associate { (name, _, doc) -> name to doc.documentElement.nodes(SHEET_NS, "c").associateBy { it.getAttribute("r") } }
    val values = mutableMapOf<CellRef, FormulaValue?>()
    val checking = mutableSetOf<CellRef>()
    var visits = 0
    fun get(ref: CellRef): FormulaValue {
        formulaCheck(++visits <= 500000)
        val sheet = cells[ref.sheet] ?: throw UnsupportedFormula()
        val cell = sheet[ref.position.address] ?: return FormulaValue.Blank
        val f = cell.child("f")
        if (f == null) return when (cell.getAttribute("t")) {
            "", "n" -> cell.child("v")?.textContent?.toBigDecimalOrNull(math)?.let(FormulaValue::Number) ?: FormulaValue.Blank
            "e" -> throw UnsupportedFormula()
            else -> FormulaValue.Other
        }
        if (ref in values) return values[ref] ?: throw UnsupportedFormula()
        formulaCheck(checking.size < 40 && checking.add(ref))
        try {
            formulaCheck(f.getAttribute("t") in setOf("", "normal"))
            val value = NumericExcelFormula(f.textContent, ref.sheet, ::get).result()
            formulaCheck(value.toDouble().isFinite() && value.scale() in -320..330)
            return FormulaValue.Number(value).also { values[ref] = it }
        } catch (e: RuntimeException) {
            if (e !is UnsupportedFormula && e !is ArithmeticException && e !is NumberFormatException) throw e
            values[ref] = null
            throw UnsupportedFormula()
        } finally {
            checking.remove(ref)
        }
    }

    val parts = linkedMapOf<String, Document>()
    var computed = 0
    var skipped = 0
    for ((name, part, doc) in sheets) {
        var changed = false
        for (cell in cells.getValue(name).values) {
            if (cell.child("f") == null) continue
            val value = try { (get(CellRef(name, address(cell.getAttribute("r")))) as FormulaValue.Number).number }
                catch (_: UnsupportedFormula) { skipped++; continue }
            val cached = cell.child("v") ?: doc.createElementNS(SHEET_NS, "v").also {
                cell.insertBefore(it, cell.child("f")?.nextSibling)
            }
            cell.setAttribute("t", "n")
            cached.textContent = value.stripTrailingZeros().toPlainString()
            changed = true
            computed++
        }
        if (changed) parts[part] = doc
    }
    return ExcelRecalculation(parts, computed, skipped)
}
