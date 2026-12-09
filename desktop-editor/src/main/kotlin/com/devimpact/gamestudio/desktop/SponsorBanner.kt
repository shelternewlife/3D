package com.devimpact.gamestudio.desktop

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.loadImageBitmap
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import java.awt.Desktop
import java.net.URI
import java.net.URL

private data class SponsorEntry(
    val id: String,
    val name: String,
    val imageUrl: String,
    val websiteUrl: String,
    val order: Int
)

private object SponsorDirectory {
    // DEMO PLACEHOLDER: replace with the real Firebase Realtime Database URL before production.
    private const val DATABASE_URL = "https://YOUR-PROJECT-default-rtdb.firebaseio.com/"
    private const val SPONSORS_PATH = "sponsors.json"
    private val json = Json { ignoreUnknownKeys = true }

    fun isConfigured(): Boolean = !DATABASE_URL.contains("YOUR-PROJECT")

    fun fetch(): List<SponsorEntry> {
        check(isConfigured()) { "Firebase URL is still the demo placeholder. Add the real Realtime Database URL." }
        val endpoint = URL(DATABASE_URL.trimEnd('/') + "/" + SPONSORS_PATH)
        val connection = endpoint.openConnection().apply {
            connectTimeout = 8_000
            readTimeout = 8_000
            setRequestProperty("Accept", "application/json")
        }
        val body = try {
            connection.getInputStream().bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            (connection as? java.net.HttpURLConnection)?.disconnect()
        }
        if (body == "null" || body.isBlank()) return emptyList()
        val root = json.parseToJsonElement(body)
        val records = when (root) {
            is JsonObject -> root.entries.map { it.key to it.value }
            is JsonArray -> root.mapIndexed { index, value -> index.toString() to value }
            else -> emptyList()
        }
        return records.mapNotNull { (key, value) ->
            val fields = value as? JsonObject ?: return@mapNotNull null
            val enabled = fields["enabled"]?.jsonPrimitive?.booleanOrNull ?: true
            if (!enabled) return@mapNotNull null
            val image = fields["imageUrl"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val website = fields["websiteUrl"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val name = fields["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifBlank { key }
            if (!image.startsWith("https://", true) || !website.startsWith("https://", true)) return@mapNotNull null
            SponsorEntry(key, name, image, website, fields["order"]?.jsonPrimitive?.intOrNull ?: Int.MAX_VALUE)
        }.sortedWith(compareBy<SponsorEntry> { it.order }.thenBy { it.name.lowercase() })
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SponsorBanner() {
    val isArabic = remember { java.util.Locale.getDefault().language.equals("ar", ignoreCase = true) }
    val direction = if (isArabic) LayoutDirection.Rtl else LayoutDirection.Ltr
    var sponsors by remember { mutableStateOf<List<SponsorEntry>>(emptyList()) }
    var connectionMessage by remember {
        mutableStateOf(
            if (SponsorDirectory.isConfigured()) "" else
                if (isArabic) "رابط Firebase تجريبي — أضف رابط قاعدة البيانات الحقيقي لاحقًا" else
                    "Firebase demo URL — add the real database URL later"
        )
    }

    LaunchedEffect(Unit) {
        while (true) {
            if (SponsorDirectory.isConfigured()) {
                runCatching { withContext(Dispatchers.IO) { SponsorDirectory.fetch() } }
                    .onSuccess {
                        sponsors = it
                        connectionMessage = if (it.isEmpty()) {
                            if (isArabic) "لا يوجد داعمون مفعّلون حاليًا" else "No active supporters yet"
                        } else ""
                    }
                    .onFailure {
                        connectionMessage = if (isArabic) "تعذّر تحميل شعارات الداعمين" else "Could not load supporter logos"
                        ConsoleLogStore.error("Sponsor Banner", it.message ?: it.javaClass.simpleName)
                    }
            }
            delay(5 * 60 * 1000L)
        }
    }

    CompositionLocalProvider(LocalLayoutDirection provides direction) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(10.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().height(66.dp).padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Column(modifier = Modifier.weight(0.22f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(if (isArabic) "بدعم من" else "SUPPORTED BY",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary, maxLines = 1)
                    Text(if (isArabic) "شركاؤنا وداعمونا" else "OUR PARTNERS",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
                if (sponsors.isEmpty()) {
                    Text(connectionMessage, modifier = Modifier.weight(0.78f),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                } else {
                    Row(
                        modifier = Modifier.weight(0.78f).basicMarquee(
                            iterations = Int.MAX_VALUE, initialDelayMillis = 0, velocity = 34.dp
                        ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(22.dp)
                    ) {
                        repeat(2) { sponsors.forEach { SponsorLogo(it) } }
                    }
                }
            }
        }
    }
}

@Composable
private fun SponsorLogo(sponsor: SponsorEntry) {
    var bitmap by remember(sponsor.imageUrl) { mutableStateOf<ImageBitmap?>(null) }
    var failed by remember(sponsor.imageUrl) { mutableStateOf(false) }
    LaunchedEffect(sponsor.imageUrl) {
        runCatching {
            withContext(Dispatchers.IO) {
                URL(sponsor.imageUrl).openConnection().apply {
                    connectTimeout = 8_000
                    readTimeout = 8_000
                }.getInputStream().use { loadImageBitmap(it) }
            }
        }.onSuccess { bitmap = it }.onFailure { failed = true }
    }
    Row(
        modifier = Modifier.clickable {
            runCatching {
                require(Desktop.isDesktopSupported()) { "Browser opening is not supported on this computer." }
                val desktop = Desktop.getDesktop()
                require(desktop.isSupported(Desktop.Action.BROWSE)) { "No browser action is available." }
                desktop.browse(URI(sponsor.websiteUrl))
            }.onFailure {
                ConsoleLogStore.error("Sponsor Banner", "Could not open sponsor website: " + (it.message ?: it.javaClass.simpleName))
            }
        }.padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (bitmap != null) {
            Image(bitmap = bitmap!!, contentDescription = sponsor.name, modifier = Modifier.size(width = 88.dp, height = 42.dp))
        } else {
            Box(modifier = Modifier.size(width = 88.dp, height = 42.dp), contentAlignment = Alignment.Center) {
                Text(if (failed) sponsor.name.take(12) else "…",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
