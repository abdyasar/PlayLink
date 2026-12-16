package com.abdyasar.playlink

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.DateFormat
import java.util.Date

private data class InstalledApp(
    val label: String,
    val packageName: String,
    val icon: Bitmap?,
    val isSystem: Boolean,
    val firstInstall: Long,
    val lastUpdate: Long,
    val installedVersion: String
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { PlayLinkScreen() }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlayLinkScreen() {
    val context = LocalContext.current
    var apps by remember { mutableStateOf<List<InstalledApp>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var selectedTab by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf("Alfabetik") }
    var menuExpanded by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var mirrorResults by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var mirrorLoading by remember { mutableStateOf<Set<String>>(emptySet()) }
    var hideNotOnPlayStore by remember { mutableStateOf(false) }
    var playStoreStatus by remember { mutableStateOf<Map<String, Boolean?>>(emptyMap()) }
    var checkingPlayStore by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val pm = context.packageManager
        apps = pm.getInstalledApplications(0).mapNotNull { info ->
            try {
                val label = pm.getApplicationLabel(info).toString()
                val drawable = pm.getApplicationIcon(info)
                val bitmap = Bitmap.createBitmap(
                    drawable.intrinsicWidth.coerceAtLeast(1),
                    drawable.intrinsicHeight.coerceAtLeast(1),
                    Bitmap.Config.ARGB_8888
                )
                val canvas = Canvas(bitmap)
                drawable.setBounds(0, 0, canvas.width, canvas.height)
                drawable.draw(canvas)
                val pi = pm.getPackageInfo(info.packageName, 0)
                InstalledApp(
                    label, info.packageName, bitmap,
                    (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0 ||
                        (info.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0,
                    pi.firstInstallTime, pi.lastUpdateTime, pi.versionName ?: "?"
                )
            } catch (_: Exception) { null }
        }
        loading = false
    }

    val visibleApps = remember(apps, selectedTab, query, sort, hideNotOnPlayStore, playStoreStatus) {
        val filtered = apps.filter {
            it.isSystem == (selectedTab == 0) &&
                (it.label.contains(query, true) || it.packageName.contains(query, true)) &&
                !(hideNotOnPlayStore && selectedTab == 0 && playStoreStatus[it.packageName] == false)
        }
        when (sort) {
            "Son güncellenen" -> filtered.sortedByDescending { it.lastUpdate }
            "Son yüklenen" -> filtered.sortedByDescending { it.firstInstall }
            else -> filtered.sortedBy { it.label.lowercase() }
        }
    }

    MaterialTheme {
        Scaffold(
            topBar = {
                TopAppBar(title = { Text("PlayLink", style = MaterialTheme.typography.headlineSmall) })
            }
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp)) {
                Button(
                    onClick = {
                        val updatesIntent = Intent(
                            Intent.ACTION_VIEW,
                            android.net.Uri.parse("market://my-apps")
                        ).setPackage("com.android.vending")
                        try {
                            context.startActivity(updatesIntent)
                        } catch (_: Exception) {
                            val playStoreIntent = context.packageManager
                                .getLaunchIntentForPackage("com.android.vending")
                            if (playStoreIntent != null) {
                                context.startActivity(playStoreIntent)
                            } else {
                                val webIntent = Intent(
                                    Intent.ACTION_VIEW,
                                    android.net.Uri.parse("https://play.google.com/store/apps")
                                )
                                context.startActivity(webIntent)
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !loading,
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Play Store'da Güncellemeleri Kontrol Et")
                }
                OutlinedTextField(
                    value = query, onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Uygulama ara") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp)
                )
                Spacer(Modifier.height(12.dp))
                TabRow(selectedTabIndex = selectedTab) {
                    Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text("Sistem") })
                    Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text("Kullanıcı") })
                }
                if (selectedTab == 0) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = hideNotOnPlayStore,
                            onCheckedChange = { checked ->
                                hideNotOnPlayStore = checked
                                if (checked && !checkingPlayStore) {
                                    checkingPlayStore = true
                                    scope.launch {
                                        val systemApps = apps.filter { it.isSystem && playStoreStatus[it.packageName] == null }
                                        for (app in systemApps) {
                                            val result = withContext(Dispatchers.IO) {
                                                checkPlayStoreListing(app.packageName)
                                            }
                                            playStoreStatus = playStoreStatus + (app.packageName to result)
                                        }
                                        checkingPlayStore = false
                                    }
                                }
                            }
                        )
                        Column(Modifier.weight(1f)) {
                            Text("Play Store'da olmayanları gizle", style = MaterialTheme.typography.bodyMedium)
                            if (checkingPlayStore) {
                                Text("Sistem uygulamaları kontrol ediliyor…", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("${visibleApps.size} uygulama", style = MaterialTheme.typography.labelLarge)
                    Box {
                        TextButton(onClick = { menuExpanded = true }) { Text("Sırala: $sort") }
                        DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                            listOf("Alfabetik", "Son güncellenen", "Son yüklenen").forEach {
                                DropdownMenuItem(text = { Text(it) }, onClick = {
                                    sort = it
                                    menuExpanded = false
                                })
                            }
                        }
                    }
                }
                when {
                    loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                    visibleApps.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("Uygulama bulunamadı.")
                    }
                    else -> LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(bottom = 20.dp)
                    ) {
                        items(visibleApps, key = { it.packageName }) { app ->
                            AppRow(
                                app = app,
                                mirrorResult = mirrorResults[app.packageName],
                                mirrorChecking = app.packageName in mirrorLoading,
                                onMirrorCheck = {
                                    if (app.packageName !in mirrorLoading) {
                                        mirrorLoading = mirrorLoading + app.packageName
                                        scope.launch {
                                            val result = withContext(Dispatchers.IO) {
                                                checkApkMirrorVersion(app.label, app.packageName)
                                            }
                                            mirrorResults = mirrorResults + (app.packageName to result)
                                            mirrorLoading = mirrorLoading - app.packageName
                                        }
                                    }
                                }
                            ) {
                                val market = Intent(Intent.ACTION_VIEW,
                                    android.net.Uri.parse("market://details?id=${app.packageName}"))
                                try {
                                    context.startActivity(market)
                                } catch (_: Exception) {
                                    val web = Intent(Intent.ACTION_VIEW,
                                        android.net.Uri.parse("https://play.google.com/store/apps/details?id=${app.packageName}"))
                                    context.startActivity(web)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppRow(
    app: InstalledApp,
    mirrorResult: String?,
    mirrorChecking: Boolean,
    onMirrorCheck: () -> Unit,
    onStoreClick: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (app.icon != null) {
                Image(bitmap = app.icon.asImageBitmap(), contentDescription = null,
                    modifier = Modifier.size(44.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(app.label, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                Text(app.packageName, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                Text("Yüklü sürüm: ${app.installedVersion}", style = MaterialTheme.typography.labelSmall)
                Text(
                    mirrorResult?.let { "APKMirror sürümü: $it" }
                        ?: "APKMirror sürümü: Henüz kontrol edilmedi",
                    style = MaterialTheme.typography.labelSmall
                )
                TextButton(onClick = onMirrorCheck, enabled = !mirrorChecking) {
                    if (mirrorChecking) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                    } else {
                        Text("APKMirror'da sürümü bul", fontSize = 12.sp)
                    }
                }
                Text("Yüklenme: ${DateFormat.getDateInstance().format(Date(app.firstInstall))}",
                    style = MaterialTheme.typography.labelSmall)
                Text("Güncelleme: ${DateFormat.getDateInstance().format(Date(app.lastUpdate))}",
                    style = MaterialTheme.typography.labelSmall)
            }
            TextButton(onClick = onStoreClick) { Text("Play Store", fontSize = 12.sp) }
        }
    }
}


private fun checkApkMirrorVersion(appLabel: String, packageName: String): String {
    fun fetchPage(url: String): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15000
            readTimeout = 15000
            instanceFollowRedirects = true
            setRequestProperty(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 Chrome/130.0.0.0 Mobile Safari/537.36"
            )
            setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            setRequestProperty("Accept-Language", "en-US,en;q=0.9")
            setRequestProperty("Referer", "https://www.apkmirror.com/")
        }
        return try {
            val code = connection.responseCode
            if (code !in 200..299) throw java.io.IOException("HTTP $code")
            connection.inputStream.bufferedReader().use { it.readText().take(2000000) }
        } finally {
            connection.disconnect()
        }
    }

    return try {
        // APKMirror's WordPress search indexes app names, not Android package IDs.
        // Search by the visible app name, then verify package ID on each candidate page.
        val terms = listOf(appLabel, packageName).distinct()
        val candidates = linkedSetOf<String>()
        for (term in terms) {
            val query = URLEncoder.encode(term, "UTF-8")
            val html = fetchPage("https://www.apkmirror.com/?s=$query")
            Regex("""(?is)href=["']([^"'#]+)["']""")
                .findAll(html)
                .map { it.groupValues[1].trim() }
                .filter {
                    it.contains("/apk/") &&
                        !it.contains("/tag/") &&
                        !it.contains("/category/") &&
                        !it.contains("/author/")
                }
                .forEach {
                    try {
                        candidates.add(URL(URL("https://www.apkmirror.com/"), it)
                            .toString().substringBefore("#").substringBefore("?"))
                    } catch (_: Exception) { }
                }
            if (candidates.size >= 30) break
        }

        if (candidates.isEmpty()) return "APKMirror arama sonucu alınamadı"

        val versionPatterns = listOf(
            Regex("""(?is)itemprop=["']softwareVersion["'][^>]*content=["']([^"']+)["']"""),
            Regex("""(?is)"softwareVersion"\s*:\s*"([^"]+)""""),
            Regex("""(?is)Version</[^>]+>\s*<[^>]+>\s*([^<]+)""")
        )

        for (link in candidates.take(30)) {
            val page = try { fetchPage(link) } catch (_: Exception) { continue }
            if (!page.contains(packageName, ignoreCase = true)) continue
            val version = versionPatterns.firstNotNullOfOrNull {
                it.find(page)?.groupValues?.getOrNull(1)
            }?.replace("&amp;", "&")?.trim()?.takeIf { it.isNotBlank() }
            if (version != null) return version
        }
        "APKMirror'da paket kimliğiyle eşleşen sürüm bulunamadı"
    } catch (e: Exception) {
        when {
            e.message?.contains("403") == true -> "APKMirror erişimi Cloudflare tarafından engellendi (403)"
            e.message?.contains("429") == true -> "APKMirror geçici istek sınırı koydu (429)"
            else -> "APKMirror'a erişilemedi"
        }
    }
}


/**
 * Returns true when a Play Store listing is detected, false when the page
 * clearly indicates that the listing does not exist, and null when the
 * response is inconclusive (those apps remain visible).
 */
private fun checkPlayStoreListing(packageName: String): Boolean? {
    val connection = try {
        (URL("https://play.google.com/store/apps/details?id=${URLEncoder.encode(packageName, "UTF-8")}&hl=tr&gl=TR")
            .openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 7000
            readTimeout = 7000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 Chrome/130.0.0.0 Mobile Safari/537.36")
            setRequestProperty("Accept-Language", "tr-TR,tr;q=0.9,en;q=0.8")
        }
    } catch (_: Exception) {
        return null
    }

    return try {
        val code = connection.responseCode
        if (code == 404 || code == 410) return false
        if (code !in 200..299) return null
        val html = connection.inputStream.bufferedReader().use { it.readText().take(1500000) }
        val notFoundMarkers = listOf(
            "We're sorry, the requested URL was not found",
            "İstenen URL bu sunucuda bulunamadı",
            "Item not found",
            "Uygulama bulunamadı"
        )
        if (notFoundMarkers.any { html.contains(it, ignoreCase = true) }) return false
        val hasListingMetadata =
            html.contains("og:title", ignoreCase = true) ||
            html.contains("application-name", ignoreCase = true) ||
            html.contains(packageName, ignoreCase = true)
        if (hasListingMetadata) true else null
    } catch (_: Exception) {
        null
    } finally {
        connection.disconnect()
    }
}
