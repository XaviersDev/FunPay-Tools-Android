package ru.allisighs.funpaytools

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Calendar
import java.util.Locale

/*
 * Продажи по играм и категориям за выбранный период: сколько заказов и на какую сумму.
 * Для каждой категории можно задать процент сотруднику, тогда рядом считается сумма к выплате.
 * Нужно, когда часть товаров выдаётся автоматически, а по части работают сотрудники за процент,
 * чтобы в конце месяца не считать всё вручную. Отчёт можно скопировать текстом.
 */

private data class Money(val byCur: Map<String, Double>) {
    operator fun plus(o: Money) = Money((byCur.keys + o.byCur.keys).associateWith { (byCur[it] ?: 0.0) + (o.byCur[it] ?: 0.0) })
    fun times(k: Double) = Money(byCur.mapValues { it.value * k })
    fun fmt(): String = if (byCur.isEmpty()) "0 ₽" else byCur.entries.joinToString(" + ") { (c, v) -> fmtNum(v) + " " + c }
    companion object { val ZERO = Money(emptyMap()) }
}

private fun fmtNum(v: Double): String {
    val s = String.format(Locale("ru"), "%,.2f", v)
    return if (s.endsWith(",00")) s.dropLast(3) else s
}

private fun currencyOf(price: String) = when {
    price.contains("$") -> "$"
    price.contains("€") -> "€"
    else -> "₽"
}

private class CatRow(val game: String, val category: String, val count: Int, val money: Money)

private val MSK: java.util.TimeZone = java.util.TimeZone.getTimeZone("Europe/Moscow")

private val PERIODS = listOf(
    "today" to "Сегодня",
    "yesterday" to "Вчера",
    "week" to "7 дней",
    "month" to "Этот месяц",
    "prev" to "Прошлый месяц",
    "all" to "Всё время"
)

/** Границы периода [from, to) в миллисекундах; null для "всё время". Сутки по Москве, как даты заказов на FunPay. */
private fun periodRange(key: String, now: Long): Pair<Long, Long>? {
    fun dayStart(shiftDays: Int) = Calendar.getInstance(MSK).apply {
        timeInMillis = now; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        add(Calendar.DAY_OF_MONTH, shiftDays)
    }.timeInMillis
    fun monthStart(shift: Int) = Calendar.getInstance(MSK).apply {
        timeInMillis = now; set(Calendar.DAY_OF_MONTH, 1); set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        add(Calendar.MONTH, shift)
    }.timeInMillis
    return when (key) {
        "today" -> dayStart(0) to Long.MAX_VALUE
        "yesterday" -> dayStart(-1) to dayStart(0)
        "week" -> dayStart(-6) to Long.MAX_VALUE
        "month" -> monthStart(0) to Long.MAX_VALUE
        "prev" -> monthStart(-1) to monthStart(0)
        else -> null
    }
}

@Composable
fun SalesBreakdownCard(sales: List<FunPayRepository.SaleItem>, theme: AppTheme, fullyLoaded: Boolean) {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("sales_split", Context.MODE_PRIVATE) }
    val accent = ThemeManager.parseColor(theme.accentColor)
    val textPri = ThemeManager.parseColor(theme.textPrimaryColor)
    val textSec = ThemeManager.parseColor(theme.textSecondaryColor)
    val surf = ThemeManager.parseColor(theme.surfaceColor)

    var period by rememberSaveable { mutableStateOf(prefs.getString("period", "month") ?: "month") }
    var withPending by rememberSaveable { mutableStateOf(prefs.getBoolean("with_pending", false)) }
    var expanded by remember { mutableStateOf(setOf<String>()) }
    var pctVersion by remember { mutableIntStateOf(0) }
    var editPct by remember { mutableStateOf<Pair<String, String>?>(null) }

    fun pctKey(game: String, cat: String) = "pct|$game|$cat"
    fun pctOf(game: String, cat: String): Float = prefs.getFloat(pctKey(game, cat), 0f)

    val now = remember(sales, period) { System.currentTimeMillis() }
    val rows: List<CatRow> = remember(sales, period, withPending) {
        val range = periodRange(period, now)
        sales.asSequence()
            .filter { it.status == "closed" || (withPending && it.status == "paid") }
            .filter { s ->
                if (range == null) true else {
                    val t = FpDates.parse(s.date, now)
                    t != null && t >= range.first && t < range.second
                }
            }
            .groupBy { (it.game.ifBlank { "Без игры" }) to (it.category.ifBlank { "Без категории" }) }
            .map { (k, list) ->
                CatRow(k.first, k.second, list.size,
                    list.fold(Money.ZERO) { acc, s -> acc + Money(mapOf(currencyOf(s.price) to s.priceValue)) })
            }
            .sortedWith(compareBy<CatRow> { it.game.lowercase() }.thenByDescending { it.money.byCur.values.sum() })
            .toList()
    }
    val games = remember(rows) { rows.groupBy { it.game }.entries.sortedByDescending { e -> e.value.sumOf { it.money.byCur.values.sum() } } }

    @Suppress("UNUSED_VARIABLE") val pv = pctVersion
    val totalMoney = rows.fold(Money.ZERO) { a, r -> a + r.money }
    val totalCount = rows.sumOf { it.count }
    val totalPayout = rows.fold(Money.ZERO) { a, r -> val p = pctOf(r.game, r.category); if (p > 0f) a + r.money.times(p / 100.0) else a }

    editPct?.let { (g, c) ->
        var txt by remember(g, c) { mutableStateOf(pctOf(g, c).let { if (it > 0f) fmtNum(it.toDouble()) else "" }) }
        AlertDialog(
            onDismissRequest = { editPct = null },
            containerColor = ThemeManager.dialogSurface(theme),
            title = { Text("Процент сотруднику", color = textPri, fontSize = 17.sp) },
            text = {
                Column {
                    Text("$g, $c", color = textSec, fontSize = 13.sp)
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = txt, onValueChange = { v -> txt = v.filter { it.isDigit() || it == ',' || it == '.' }.take(6) },
                        singleLine = true, suffix = { Text("%") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        colors = OutlinedTextFieldDefaults.colors(focusedTextColor = textPri, unfocusedTextColor = textPri, focusedBorderColor = accent),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text("Пусто или 0: без процента", color = textSec, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val v = txt.replace(',', '.').toFloatOrNull()?.coerceIn(0f, 100f) ?: 0f
                    prefs.edit().apply { if (v > 0f) putFloat(pctKey(g, c), v) else remove(pctKey(g, c)) }.apply()
                    pctVersion++; editPct = null
                }) { Text("Сохранить", color = accent) }
            },
            dismissButton = { TextButton(onClick = { editPct = null }) { Text("Отмена", color = textSec) } }
        )
    }

    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)
        .clip(RoundedCornerShape(12.dp)).background(surf).padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("По играм и категориям", color = textPri, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, modifier = Modifier.weight(1f))
            if (rows.isNotEmpty()) {
                Icon(Icons.Default.ContentCopy, "Скопировать отчёт", tint = textSec,
                    modifier = Modifier.size(34.dp).clip(RoundedCornerShape(50)).clickable {
                        val label = PERIODS.firstOrNull { it.first == period }?.second ?: ""
                        val sb = StringBuilder("Продажи FunPay: $label\n")
                        for ((game, list) in games) {
                            sb.append("\n").append(game).append("\n")
                            for (r in list) {
                                sb.append("  ").append(r.category).append(": ").append(r.count).append(" шт., ").append(r.money.fmt())
                                val p = pctOf(r.game, r.category)
                                if (p > 0f) sb.append(", ").append(fmtNum(p.toDouble())).append("% = ").append(r.money.times(p / 100.0).fmt())
                                sb.append("\n")
                            }
                        }
                        sb.append("\nИтого: ").append(totalCount).append(" шт., ").append(totalMoney.fmt())
                        if (totalPayout.byCur.isNotEmpty()) sb.append("\nК выплате сотрудникам: ").append(totalPayout.fmt())
                        (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("sales", sb.toString()))
                        Toast.makeText(ctx, "Отчёт скопирован", Toast.LENGTH_SHORT).show()
                    }.padding(7.dp))
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PERIODS.forEach { (k, label) ->
                val sel = k == period
                Text(label, color = if (sel) accent else textSec, fontSize = 12.5.sp, fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                    modifier = Modifier.clip(RoundedCornerShape(50))
                        .background(if (sel) accent.copy(alpha = 0.14f) else textSec.copy(alpha = 0.08f))
                        .clickable { period = k; prefs.edit().putString("period", k).apply() }
                        .padding(horizontal = 11.dp, vertical = 6.dp))
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp).clickable {
            withPending = !withPending; prefs.edit().putBoolean("with_pending", withPending).apply()
        }, verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = withPending, onCheckedChange = { withPending = it; prefs.edit().putBoolean("with_pending", it).apply() },
                colors = CheckboxDefaults.colors(checkedColor = accent))
            Text("Учитывать оплаченные, но ещё не подтверждённые", color = textSec, fontSize = 12.sp)
        }
        if (!fullyLoaded && period != "today" && period != "yesterday") {
            Text("История ещё догружается, суммы могут вырасти.", color = textSec.copy(alpha = 0.8f), fontSize = 11.sp, modifier = Modifier.padding(bottom = 4.dp))
        }

        if (rows.isEmpty()) {
            Text("За этот период закрытых продаж нет.", color = textSec, fontSize = 13.sp, modifier = Modifier.padding(vertical = 10.dp))
            return@Column
        }

        games.forEach { (game, list) ->
            val gMoney = list.fold(Money.ZERO) { a, r -> a + r.money }
            val gCount = list.sumOf { it.count }
            val open = game in expanded || games.size == 1
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                    .clickable { expanded = if (game in expanded) expanded - game else expanded + game }
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(game, color = textPri, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("$gCount шт., категорий: ${list.size}", color = textSec, fontSize = 11.5.sp)
                }
                Text(gMoney.fmt(), color = accent, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Icon(if (open) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, null, tint = textSec, modifier = Modifier.padding(start = 4.dp).size(20.dp))
            }
            if (open) list.forEach { r ->
                val p = pctOf(r.game, r.category)
                Row(Modifier.fillMaxWidth().padding(start = 12.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(r.category, color = textPri, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            "${r.count} шт., ${r.money.fmt()}" + if (p > 0f) ". К выплате: ${r.money.times(p / 100.0).fmt()}" else "",
                            color = textSec, fontSize = 11.5.sp
                        )
                    }
                    Text(
                        if (p > 0f) fmtNum(p.toDouble()) + "%" else "+ %",
                        color = if (p > 0f) accent else textSec, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clip(RoundedCornerShape(50))
                            .border(0.8.dp, (if (p > 0f) accent else textSec).copy(alpha = 0.35f), RoundedCornerShape(50))
                            .clickable { editPct = r.game to r.category }
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
        }
        HorizontalDivider(color = textSec.copy(alpha = 0.12f), modifier = Modifier.padding(vertical = 6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Итого: $totalCount шт.", color = textPri, fontSize = 13.sp, modifier = Modifier.weight(1f))
            Text(totalMoney.fmt(), color = textPri, fontWeight = FontWeight.Bold, fontSize = 14.sp)
        }
        if (totalPayout.byCur.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
                Text("К выплате сотрудникам", color = textSec, fontSize = 12.5.sp, modifier = Modifier.weight(1f))
                Text(totalPayout.fmt(), color = accent, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
            }
        }
    }
}
