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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.net.HttpURLConnection
import java.net.URL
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

private data class StoreCheck(val storeVersion: String?, val updateAvailable: Boolean)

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
    val scope = rememberCoroutineScope()
    var apps by remember { mutableStateOf<List<InstalledApp>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var selectedTab by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf("Alfabetik") }
    var menuExpanded by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(false) }
    var checkResults by remember { mutableStateOf<Map<String, StoreCheck>>(emptyMap()) }
    var checkedCount by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) {
            val pm = context.packageManager
            pm.getInstalledApplications(0).mapNotNull { info ->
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
        }
        loading = false
    }

    val visibleApps = remember(apps, selectedTab, query, sort) {
        val filtered = apps.filter {
            it.isSystem == (selectedTab == 0) &&
                (it.label.contains(query, true) || it.packageName.contains(query, true))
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
                        if (!checking) {
                            checking = true
                            checkedCount = 0
                            checkResults = emptyMap()
                            scope.launch {
                                val semaphore = Semaphore(permits = 5)
                                val results = withContext(Dispatchers.IO) {
                                    kotlinx.coroutines.coroutineScope {
                                        apps.map { app ->
                                            async {
                                                semaphore.withPermit {
                                                    val result = checkPlayStoreVersion(app)
                                                    withContext(Dispatchers.Main) {
                                                        checkedCount += 1
                                                        checkResults = checkResults + (app.packageName to result)
                                                    }
                                                    app.packageName to result
                                                }
                                            }
                                        }.awaitAll().toMap()
                                    }
                                }
                                checkResults = results
                                checking = false
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !loading && !checking,
                    shape = RoundedCornerShape(12.dp)
                ) {
                    if (checking) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(Modifier.width(10.dp))
                        Text("Kontrol ediliyor: $checkedCount / ${apps.size}")
                    } else {
                        Text("Tüm Güncellemeleri Kontrol Et")
                    }
                }
                if (checkResults.isNotEmpty() || checking) {
                    val updates = checkResults.values.count { it.updateAvailable }
                    val readable = checkResults.values.count { it.storeVersion != null }
                    Text(
                        if (checking) "Play Store sürümleri karşılaştırılıyor…"
                        else "Kontrol: $readable mağaza kaydı • $updates güncelleme bulundu",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 6.dp, bottom = 4.dp)
                    )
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
                            AppRow(app, checkResults[app.packageName]) {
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

private fun checkPlayStoreVersion(app: InstalledApp): StoreCheck {
    var connection: HttpURLConnection? = null
    return try {
        connection = (URL("https://play.google.com/store/apps/details?id=${app.packageName}&hl=tr&gl=TR")
            .openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 7000
            readTimeout = 7000
            setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 Chrome/130.0.0.0 Mobile Safari/537.36")
            setRequestProperty("Accept-Language", "tr-TR,tr;q=0.9,en;q=0.8")
        }
        val html = connection.inputStream.bufferedReader().use { it.readText().take(1_500_000) }
        val patterns = listOf(
            Regex("""(?i)"softwareVersion"\s*:\s*"([^"]+)""""),
            Regex("""(?i)itemprop=["']softwareVersion["'][^>]*content=["']([^"']+)["']"""),
            Regex("""(?i)content=["']([^"']+)["'][^>]*itemprop=["']softwareVersion["']""")
        )
        val version = patterns.firstNotNullOfOrNull { it.find(html)?.groupValues?.getOrNull(1) }
            ?.replace("&amp;", "&")?.trim()
            ?.takeIf { it.isNotBlank() && !it.equals("Varies with device", true) }
        if (version == null) StoreCheck(null, false)
        else StoreCheck(version, compareVersions(version, app.installedVersion) > 0)
    } catch (_: Exception) {
        StoreCheck(null, false)
    } finally {
        connection?.disconnect()
    }
}

private fun compareVersions(store: String, installed: String): Int {
    fun parts(value: String): List<String> =
        Regex("\\d+|[A-Za-z]+").findAll(value).map { it.value }.toList()
    val a = parts(store)
    val b = parts(installed)
    for (i in 0 until maxOf(a.size, b.size)) {
        val x = a.getOrNull(i) ?: "0"
        val y = b.getOrNull(i) ?: "0"
        val xn = x.toLongOrNull()
        val yn = y.toLongOrNull()
        val result = if (xn != null && yn != null) xn.compareTo(yn)
            else if (xn != null) 1
            else if (yn != null) -1
            else x.compareTo(y, ignoreCase = true)
        if (result != 0) return result
    }
    return 0
}

@Composable
private fun AppRow(app: InstalledApp, result: StoreCheck?, onStoreClick: () -> Unit) {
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
                if (result != null) {
                    val status = when {
                        result.updateAvailable -> "Güncelleme var: ${result.storeVersion}"
                        result.storeVersion != null -> "Güncel • Mağaza: ${result.storeVersion}"
                        else -> "Mağaza sürümü okunamadı"
                    }
                    Text(status, style = MaterialTheme.typography.labelSmall,
                        color = if (result.updateAvailable) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant)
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
