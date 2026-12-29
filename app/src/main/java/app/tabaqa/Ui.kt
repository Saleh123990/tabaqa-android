package app.tabaqa

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.*

val INK = Color(0xFF5B3216); val GOLD = Color(0xFFFFD046); val HEAT = Color(0xFFD96B00); val SEA = Color(0xFF5E7F1E)
private val Light = lightColorScheme(primary = INK, onPrimary = Color.White, primaryContainer = Color(0xFFFFE2BF), onPrimaryContainer = INK, secondary = Color(0xFFAD5200), onSecondary = Color.White, secondaryContainer = Color(0xFFFFDD8A), onSecondaryContainer = Color(0xFF4A2600), tertiary = HEAT,
    background = Color(0xFFFBF3E6), onBackground = Color(0xFF2E1A0F), surface = Color(0xFFFBF3E6), onSurface = Color(0xFF2E1A0F), surfaceVariant = Color(0xFFF3E3CB), onSurfaceVariant = Color(0xFF74553F), surfaceContainer = Color.White, surfaceContainerLow = Color.White, surfaceContainerHigh = Color.White, surfaceContainerHighest = Color(0xFFF3E3CB), outline = Color(0xFFA98B72), outlineVariant = Color(0xFFE8D5BC), error = Color(0xFFB3322E))
private val Dark = darkColorScheme(primary = Color(0xFFFF9F45), onPrimary = Color(0xFF2B1608), primaryContainer = Color(0xFF6B3A14), onPrimaryContainer = Color(0xFFFFE2C4), secondary = Color(0xFFFFD046), onSecondary = Color(0xFF2B1608), secondaryContainer = Color(0xFF5E4409), onSecondaryContainer = Color(0xFFFFE08A), tertiary = GOLD,
    background = Color(0xFF21140D), onBackground = Color(0xFFFBEBDA), surface = Color(0xFF21140D), onSurface = Color(0xFFFBEBDA), surfaceVariant = Color(0xFF432B1D), onSurfaceVariant = Color(0xFFCDB199), surfaceContainer = Color(0xFF321F14), surfaceContainerLow = Color(0xFF321F14), surfaceContainerHigh = Color(0xFF3C2619), surfaceContainerHighest = Color(0xFF48301F), outline = Color(0xFF9A7C65), outlineVariant = Color(0xFF553B2B), error = Color(0xFFFF9C94))

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
private val Alexandria = FontFamily(listOf(300, 400, 500, 600, 700).map { Font(R.font.alexandria, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it))) })

val LocalDark = staticCompositionLocalOf { false }
/** Colours with a meaning: they stay the same whatever the wallpaper is. */
val hot @Composable get() = if (LocalDark.current) GOLD else HEAT
val good @Composable get() = if (LocalDark.current) Color(0xFFB4CF6E) else SEA

val canWallpaper = Build.VERSION.SDK_INT >= 31
@SuppressLint("NewApi")
fun colors(c: Context, dark: Boolean, wallpaper: Boolean, black: Boolean): ColorScheme {
    val s = when { !wallpaper || !canWallpaper -> if (dark) Dark else Light; dark -> dynamicDarkColorScheme(c)
        // like our own light colours: white panels on a tinted page
        else -> dynamicLightColorScheme(c).let { it.copy(background = it.surfaceContainer, surface = it.surfaceContainer, surfaceContainer = it.surfaceContainerLowest, surfaceContainerLow = it.surfaceContainerLowest, surfaceContainerHigh = it.surfaceContainerLowest) } }
    return if (dark && black) s.copy(background = Color.Black, surface = Color.Black) else s
}
@Composable fun Theme(store: Store, content: @Composable () -> Unit) {
    val c = LocalContext.current; val conf = LocalConfiguration.current; val dark = when (store.theme) { "light" -> false; "dark" -> true; else -> isSystemInDarkTheme() }
    val scheme = remember(conf, dark, store.wallpaper, store.black) { colors(c, dark, store.wallpaper, store.black) }
    LaunchedEffect(dark) { val bars = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT) { dark }; (c as? ComponentActivity)?.enableEdgeToEdge(bars, bars) }
    fun t(size: Int, line: Int, w: Int) = TextStyle(fontFamily = Alexandria, fontSize = size.sp, lineHeight = line.sp, fontWeight = FontWeight(w), fontFeatureSettings = "tnum")
    MaterialTheme(scheme, typography = Typography(displayMedium = t(46, 52, 600), headlineSmall = t(22, 32, 600), titleLarge = t(19, 28, 600), titleMedium = t(16, 24, 600), titleSmall = t(14, 21, 600), bodyLarge = t(15, 24, 400), bodyMedium = t(14, 22, 400), bodySmall = t(12, 19, 400), labelLarge = t(14, 20, 600), labelMedium = t(12, 17, 500), labelSmall = t(11, 16, 500)),
        shapes = Shapes(small = RoundedCornerShape(8.dp), medium = RoundedCornerShape(14.dp), large = RoundedCornerShape(20.dp), extraLarge = RoundedCornerShape(24.dp))) {
        CompositionLocalProvider(LocalDark provides dark, LocalLayoutDirection provides if (arabic) LayoutDirection.Rtl else LayoutDirection.Ltr) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background, content = content) }
    }
}
val soft @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant
@Composable fun Ltr(c: @Composable () -> Unit) = CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr, content = c)

@Composable fun Panel(title: String? = null, m: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Surface(m.fillMaxWidth(), MaterialTheme.shapes.large, MaterialTheme.colorScheme.surfaceContainer) {
    Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) { if (title != null) Text(title, style = MaterialTheme.typography.titleMedium); content() }
}
@Composable fun Note(text: String, bad: Boolean = false, action: String? = null, m: Modifier = Modifier, on: () -> Unit = {}) = Surface(m.fillMaxWidth(), MaterialTheme.shapes.medium, if (bad) MaterialTheme.colorScheme.error.copy(alpha = .14f) else MaterialTheme.colorScheme.secondaryContainer) {
    Row(Modifier.padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp).heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) { Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium); if (action != null) TextButton(on) { Text(action) } else Spacer(Modifier.width(8.dp)) }
}
@Composable fun Ask(title: String, text: String, yes: String, danger: Boolean = false, no: () -> Unit, on: () -> Unit) = AlertDialog(no, { Button({ no(); on() }, colors = if (danger) ButtonDefaults.buttonColors(MaterialTheme.colorScheme.error) else ButtonDefaults.buttonColors()) { Text(yes) } }, dismissButton = { TextButton(no) { Text(tr("تراجع", "Back")) } }, title = { Text(title) }, text = { Text(text) })
@Composable fun Number(title: String, value: String, unit: String, quick: List<Pair<String, String>> = emptyList(), no: () -> Unit, on: (String) -> Unit) {
    var v by remember { mutableStateOf(value) }
    AlertDialog(no, { Button({ no(); on(v) }, enabled = v.toDoubleOrNull() != null) { Text(tr("تطبيق", "Apply")) } }, dismissButton = { TextButton(no) { Text(tr("تراجع", "Back")) } }, title = { Text(title) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(v, { v = it.map { c -> if (c in '٠'..'٩') '0' + (c - '٠') else if (c == ',' || c == '٫') '.' else c }.joinToString("") }, suffix = { Text(unit) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            if (quick.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) { quick.forEach { (n, q) -> AssistChip({ no(); on(q) }, { Text(n) }) } }
        }
    })
}
@Composable fun Tool(icon: ImageVector, text: String, on: Boolean = false, enabled: Boolean = true, click: () -> Unit) = Column(Modifier.widthIn(min = 64.dp).clickable(enabled, onClickLabel = text, onClick = click).background(if (on) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent, MaterialTheme.shapes.medium).padding(horizontal = 8.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    Icon(icon, null, tint = if (enabled) LocalContentColor.current else soft.copy(alpha = .4f)); Text(text, style = MaterialTheme.typography.labelSmall, maxLines = 1, color = if (enabled) LocalContentColor.current else soft.copy(alpha = .4f))
}
/** For searching: "Ender-3 V3 KE" is also found as "ender3v3ke". */
private fun plain(t: String) = t.lowercase().filter { it.isLetterOrDigit() }.map { if (it in '٠'..'٩') '0' + (it - '٠') else it }.joinToString("")
@OptIn(ExperimentalMaterial3Api::class)
@Composable fun Picker(title: String, list: List<String>, now: String, show: (String) -> String = { it }, search: Boolean = list.size > 12, no: () -> Unit, on: (String) -> Unit) {
    var q by remember { mutableStateOf("") }
    ModalBottomSheet(no, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = search)) {
        Column(Modifier.padding(horizontal = 20.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge); Spacer(Modifier.height(8.dp))
            if (search) OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), leadingIcon = { Icon(Icons.Rounded.Search, null) }, placeholder = { Text(tr("ابحث", "Search")) }, singleLine = true)
            val words = q.lowercase().split(' ').filter { it.isNotEmpty() }; val tight = plain(q)
            val twice = remember(list) { list.groupingBy(show).eachCount().filterValues { it > 1 }.keys } // the same name for two printers: say which
            androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxWidth().heightIn(max = 520.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
                val hits = list.filter { x -> words.all { it in x.lowercase() || it in show(x).lowercase() } || tight.isNotEmpty() && (tight in plain(x) || tight in plain(show(x))) }.sortedByDescending { it == now }
                items(hits.size) { i -> val x = hits[i]
                    Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable { no(); on(x) }.padding(vertical = 13.dp, horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(show(x), style = MaterialTheme.typography.bodyLarge); if ('@' in x && show(x) in twice) Text(x.substringAfter('@'), color = soft, style = MaterialTheme.typography.bodySmall) }; if (x == now) Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.secondary) } }
                if (hits.isEmpty()) item { Text(tr("لا يوجد بهذا الاسم", "Nothing with that name"), Modifier.padding(16.dp), color = soft) }
            }
        }
    }
}
private fun Modifier.clip(s: androidx.compose.ui.graphics.Shape) = this.then(Modifier.background(Color.Transparent, s))
