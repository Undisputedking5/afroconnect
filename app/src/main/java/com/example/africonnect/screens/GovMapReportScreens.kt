package com.example.africonnect.screens

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.africonnect.data.GovRepo
import com.example.africonnect.model.*
import com.example.africonnect.navigation.Nav
import com.example.africonnect.ui.components.*
import com.example.africonnect.ui.theme.Success
import com.example.africonnect.ui.theme.Sunset
import com.example.africonnect.ui.theme.Teal
import com.example.africonnect.viewmodel.AppViewModel
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.TilesOverlay
import kotlin.math.sqrt

private val KENYA_CENTER = GeoPoint(0.25, 37.9)

/**
 * Where registered youth are, as counts per ~5 km area (never individual homes;
 * areas with fewer than 3 people are hidden), plus open government jobs.
 * Pick a job to see only the youth who meet its must-haves.
 */
@Composable
fun GovMapScreen(staff: StaffRecord, app: AppViewModel, nav: Nav) {
    val context = LocalContext.current
    val jobs by app.govJobs.collectAsState()
    val dark = MaterialTheme.colorScheme.background.toArgb().let { android.graphics.Color.luminance(it) < 0.3f }
    val pickable = (if (staff.isEmployer) jobs.filter { it.postedBy == staff.uid } else jobs).filter { it.status != GovJobStatus.CLOSED }

    var jobFilter by remember { mutableStateOf<GovJob?>(null) }
    var skill by remember { mutableStateOf("") }
    var appliedSkill by remember { mutableStateOf("") }
    var data by remember { mutableStateOf<TalentMapData?>(null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var selectedCell by remember { mutableStateOf<MapCell?>(null) }
    var showJobs by remember { mutableStateOf(true) }

    LaunchedEffect(jobFilter?.id, appliedSkill) {
        loading = true; error = null; selectedCell = null
        runCatching { GovRepo.talentMap(jobFilter?.id.orEmpty(), appliedSkill) }
            .onSuccess { data = it }.onFailure { error = it.message }
        loading = false
    }

    val mapView = remember {
        MapView(context).apply {
            setMultiTouchControls(true)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            setTileSource(TileSourceFactory.MAPNIK)
            controller.setZoom(6.5)
            controller.setCenter(KENYA_CENTER)
            minZoomLevel = 3.0
        }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) mapView.onResume()
            if (e == Lifecycle.Event.ON_PAUSE) mapView.onPause()
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs); mapView.onDetach() }
    }
    LaunchedEffect(jobFilter?.id) {
        jobFilter?.takeIf { it.hasLocation }?.let { mapView.controller.animateTo(GeoPoint(it.latitude, it.longitude), 10.0, 600L) }
    }

    val cells = data?.cells.orEmpty()
    val jobPins = if (!showJobs) emptyList() else (jobFilter?.let { listOf(it) } ?: pickable).filter { it.hasLocation }
    val youthColor = Teal.toArgb()
    val jobColor = Sunset.toArgb()

    Box(Modifier.fillMaxSize()) {
        AndroidView(
            factory = { mapView },
            modifier = Modifier.fillMaxSize(),
            update = { mv ->
                mv.overlayManager.tilesOverlay.setColorFilter(if (dark) TilesOverlay.INVERT_COLORS else null)
                mv.overlays.removeAll { it is Marker }
                cells.forEach { c ->
                    mv.overlays.add(Marker(mv).apply {
                        position = GeoPoint(c.lat, c.lng)
                        title = "${c.count} youth · ${c.label}"
                        icon = countBubble(mv, youthColor, c.count)
                        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                        setOnMarkerClickListener { _, _ -> selectedCell = c; true }
                    })
                }
                jobPins.forEach { j ->
                    mv.overlays.add(Marker(mv).apply {
                        position = GeoPoint(j.latitude, j.longitude)
                        title = j.title
                        icon = countBubble(mv, jobColor, -1)
                        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                        setOnMarkerClickListener { _, _ -> nav.govJob(j.id); true }
                    })
                }
                mv.invalidate()
            }
        )

        Column(Modifier.statusBarsPadding().padding(12.dp)) {
            Surface(shape = MaterialTheme.shapes.large, shadowElevation = 4.dp) {
                Column(Modifier.padding(10.dp)) {
                    ChoicePicker(
                        "Show youth", listOf("All registered youth") + pickable.map { "Eligible for: ${it.title}" },
                        jobFilter?.let { "Eligible for: ${it.title}" } ?: "All registered youth",
                        { label -> jobFilter = pickable.firstOrNull { "Eligible for: ${it.title}" == label } },
                    )
                    Spacer(Modifier.height(8.dp))
                    SearchField(skill, { skill = it }, "Filter by skill, e.g. Driving", trailing = {
                        TextButton(onClick = { appliedSkill = skill.trim() }) { Text("Apply") }
                    })
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(showJobs, { showJobs = !showJobs }, label = { Text("Job pins") },
                    colors = FilterChipDefaults.filterChipColors(containerColor = MaterialTheme.colorScheme.surface))
                if (loading) AssistChip({}, label = { Text("Loading…") }, leadingIcon = { CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp) })
            }
        }

        Text("© OpenStreetMap contributors", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.align(Alignment.BottomStart).padding(start = 8.dp, bottom = 2.dp))

        Surface(Modifier.align(Alignment.BottomCenter).padding(12.dp).fillMaxWidth(), shape = MaterialTheme.shapes.large, shadowElevation = 6.dp) {
            Column(Modifier.padding(16.dp)) {
                val d = data
                val cell = selectedCell
                when {
                    error != null -> Text(error!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                    cell != null -> {
                        Text("${cell.count} youth around ${cell.label}", style = MaterialTheme.typography.titleMedium)
                        Text(if (jobFilter != null) "All meet the must-haves for this job." else "Registered and available for matching.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    d != null -> {
                        Text(
                            "${d.total} youth" + (if (jobFilter != null) " meet the must-haves" else " registered") + (if (appliedSkill.isNotBlank()) " with \"$appliedSkill\"" else ""),
                            style = MaterialTheme.typography.titleMedium
                        )
                        val top = d.byCounty.entries.sortedByDescending { it.value }.take(3).joinToString { "${it.key} ${it.value}" }
                        if (top.isNotBlank()) Text("Most in: $top", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (d.hidden + d.noLocation > 0) Text(
                            "${d.noLocation} have no map location; ${d.hidden} live in areas with fewer than 3 people and are hidden for privacy.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    else -> Text("Loading the map…", style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

/** A round bubble with a count (or a plain dot when count < 0). */
private fun countBubble(mv: MapView, color: Int, count: Int): BitmapDrawable {
    val density = mv.resources.displayMetrics.density
    val dp = if (count < 0) 22f else (26f + sqrt(count.toFloat().coerceAtMost(400f)) * 2.2f)
    val px = (dp * density).toInt().coerceAtLeast(12)
    val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    p.color = android.graphics.Color.WHITE
    c.drawCircle(px / 2f, px / 2f, px / 2f, p)
    p.color = color
    p.alpha = if (count < 0) 255 else 220
    c.drawCircle(px / 2f, px / 2f, px / 2f - px * 0.1f, p)
    if (count >= 0) {
        p.color = android.graphics.Color.WHITE
        p.alpha = 255
        p.textAlign = Paint.Align.CENTER
        p.typeface = Typeface.DEFAULT_BOLD
        p.textSize = px * (if (count >= 100) 0.3f else 0.38f)
        c.drawText(if (count >= 1000) "${count / 1000}k" else "$count", px / 2f, px / 2f - (p.descent() + p.ascent()) / 2, p)
    }
    return BitmapDrawable(mv.resources, bmp)
}

// ── Reports ─────────────────────────────────────────────────────────────────

@Composable
fun GovReportsScreen(staff: StaffRecord) {
    var county by remember { mutableStateOf(if (staff.isAdmin) "" else staff.county) }
    var report by remember { mutableStateOf<GovReport?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }

    LaunchedEffect(county, refresh) {
        loading = true; error = null
        runCatching { GovRepo.report(county) }.onSuccess { report = it }.onFailure { error = it.message }
        loading = false
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        AppTopBar("Reports", subtitle = county.ifBlank { "All counties" }) {
            IconButton(onClick = { refresh++ }, enabled = !loading) { Icon(Icons.Outlined.Refresh, "Refresh") }
        }
        Column(Modifier.padding(horizontal = 16.dp)) {
            CountyPicker(county, { county = it }, allowNational = true)
            Spacer(Modifier.height(12.dp))
            ErrorBanner(error)
            val r = report
            if (r == null) LoadingBox() else ReportBody(r, county, loading)
        }
    }
}

@Composable
private fun ReportBody(r: GovReport, county: String, loading: Boolean) {
    Column {
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatTile("Youth registered", "${r.youthTotal}", Icons.Outlined.Groups, Modifier.weight(1f))
                StatTile("Jobs posted", "${r.jobsTotal}", Icons.Outlined.Work, Modifier.weight(1f))
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatTile("Shortlisted", "${r.shortlisted}", Icons.Outlined.HowToReg, Modifier.weight(1f), accent = Sunset)
                StatTile("Hired", "${r.hiredTotal} / ${r.positions}", Icons.Outlined.Verified, Modifier.weight(1f), accent = Success)
            }
            Spacer(Modifier.height(16.dp))
            BreakdownCard("Hires by gender", r.hiredByGender, r.hiredTotal)
            BreakdownCard("Hires by age", r.hiredByAgeBand, r.hiredTotal)
            if (county.isBlank()) BreakdownCard("Hires by county", r.hiredByCounty.take(10), r.hiredTotal)
            BreakdownCard("Jobs by stage", r.jobsByStatus.map { GovJobStatus.label(it.first) to it.second }, r.jobsTotal)
            BreakdownCard("Registered youth by gender", r.youthByGender, r.youthTotal)
            BreakdownCard("Registered youth by age", r.youthByAgeBand, r.youthTotal)
            BreakdownCard("Registered youth by education", r.youthByEducation, r.youthTotal)
            BreakdownCard("How youth registered", r.youthBySource, r.youthTotal)
            if (county.isBlank()) BreakdownCard("Registered youth by county (top 10)", r.youthByCounty.take(10), r.youthTotal)
            Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun BreakdownCard(title: String, rows: Breakdown, total: Int) {
    AppCard(Modifier.padding(bottom = 12.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(8.dp))
        if (rows.isEmpty() || total == 0) {
            Text("No data yet", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val max = rows.maxOfOrNull { it.second }?.coerceAtLeast(1) ?: 1
        rows.forEach { (label, count) ->
            Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(120.dp), maxLines = 1)
                LinearProgressIndicator(
                    progress = { count / max.toFloat() },
                    modifier = Modifier.weight(1f).height(8.dp).clip(RoundedCornerShape(4.dp)),
                )
                Text(
                    " $count" + if (total > 0) " (${Math.round(count * 100f / total)}%)" else "",
                    style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(80.dp)
                )
            }
        }
    }
}
