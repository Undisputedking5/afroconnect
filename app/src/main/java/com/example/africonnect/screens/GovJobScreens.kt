package com.example.africonnect.screens

import android.Manifest
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.africonnect.data.GovRepo
import com.example.africonnect.model.*
import com.example.africonnect.navigation.Nav
import com.example.africonnect.ui.components.*
import com.example.africonnect.ui.theme.Gold
import com.example.africonnect.ui.theme.Success
import com.example.africonnect.ui.theme.Sunset
import com.example.africonnect.util.currentLocation
import com.example.africonnect.util.splitSkills
import com.example.africonnect.util.timeAgo
import com.example.africonnect.viewmodel.AppViewModel
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

private fun num(d: Double): String = if (d % 1.0 == 0.0) d.toLong().toString() else d.toString()

@Composable
fun GovStatusPill(status: String) {
    val cs = MaterialTheme.colorScheme
    val (bg, fg) = when (status) {
        GovJobStatus.OPEN -> cs.primaryContainer to cs.onPrimaryContainer
        GovJobStatus.SHORTLISTED, GovJobStatus.INTERVIEWING -> cs.tertiaryContainer to cs.onTertiaryContainer
        GovJobStatus.FILLED -> Color(0xFFDCFCE7) to Color(0xFF14532D)
        else -> cs.surfaceVariant to cs.onSurfaceVariant
    }
    Pill(GovJobStatus.label(status), container = bg, content = fg)
}

// ── Job list ────────────────────────────────────────────────────────────────

@Composable
fun GovJobsScreen(staff: StaffRecord, app: AppViewModel, nav: Nav) {
    val all by app.govJobs.collectAsState()
    val jobs = if (staff.isAdmin) all else all.filter { it.postedBy == staff.uid }
    var tab by remember { mutableStateOf("Active") }
    val done = setOf(GovJobStatus.FILLED, GovJobStatus.CLOSED)
    val shown = jobs.filter { if (tab == "Active") it.status !in done else it.status in done }

    Scaffold(
        topBar = { AppTopBar(if (staff.isAdmin) "All government jobs" else "My jobs", subtitle = staff.department.ifBlank { null }) },
        floatingActionButton = {
            if (staff.isEmployer || staff.isAdmin) ExtendedFloatingActionButton(
                onClick = { nav.govPost() }, icon = { Icon(Icons.Filled.Add, null) }, text = { Text("Post a job") },
                containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary,
            )
        },
        contentWindowInsets = WindowInsets(0),
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            SegmentedTabs(listOf("Active", "Finished"), tab, { tab = it }, Modifier.padding(horizontal = 16.dp))
            if (shown.isEmpty()) {
                EmptyState(
                    Icons.Outlined.WorkOutline,
                    if (tab == "Active") "No active jobs" else "No finished jobs yet",
                    if (tab == "Active") "Post a job with its must-haves and how much each factor matters. Usawa ranks every registered youth against it."
                    else "Jobs move here once all positions are filled or you close them.",
                )
            } else {
                LazyColumn(contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(shown, key = { it.id }) { j -> GovJobCard(j) { nav.govJob(j.id) } }
                }
            }
        }
    }
}

@Composable
private fun GovJobCard(j: GovJob, onClick: () -> Unit) {
    AppCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text(j.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(j.department, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
            Spacer(Modifier.width(8.dp))
            GovStatusPill(j.status)
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            MetaItem(Icons.Outlined.Place, j.county.ifBlank { "National" })
            MetaItem(Icons.Outlined.Groups, "${j.positions} position${if (j.positions == 1) "" else "s"}")
            if (j.postedAt > 0) MetaItem(Icons.Outlined.Schedule, timeAgo(j.postedAt))
        }
        Spacer(Modifier.height(6.dp))
        Text(
            when {
                j.hiredCount > 0 -> "${j.hiredCount} of ${j.positions} hired"
                j.shortlistedCount > 0 -> "${j.shortlistedCount} shortlisted"
                j.rankedAt > 0 -> "${j.rankedEligible} of ${j.rankedTotal} youth meet the must-haves"
                else -> "Not matched yet"
            },
            style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary
        )
    }
}

// ── Post / edit a job ───────────────────────────────────────────────────────

@Composable
fun PostGovJobScreen(editId: String, app: AppViewModel, nav: Nav) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val staff by app.staff.collectAsState()
    val existing = app.govJobs.collectAsState().value.firstOrNull { it.id == editId && editId.isNotBlank() }
    val key = existing?.id

    var title by remember(key) { mutableStateOf(existing?.title.orEmpty()) }
    var department by remember(key, staff) { mutableStateOf(existing?.department ?: staff?.department.orEmpty()) }
    var description by remember(key) { mutableStateOf(existing?.description.orEmpty()) }
    var positions by remember(key) { mutableStateOf((existing?.positions ?: 1).toString()) }
    var county by remember(key, staff) { mutableStateOf(existing?.county ?: staff?.county.orEmpty()) }
    var location by remember(key) { mutableStateOf(existing?.location.orEmpty()) }
    var lat by remember(key) { mutableDoubleStateOf(existing?.latitude ?: 0.0) }
    var lng by remember(key) { mutableDoubleStateOf(existing?.longitude ?: 0.0) }
    var workType by remember(key) { mutableStateOf(existing?.workType ?: "On-site") }
    var salaryMin by remember(key) { mutableStateOf(existing?.salaryMin?.takeIf { it > 0 }?.let(::num).orEmpty()) }
    var salaryMax by remember(key) { mutableStateOf(existing?.salaryMax?.takeIf { it > 0 }?.let(::num).orEmpty()) }
    var minAge by remember(key) { mutableStateOf((existing?.minAge ?: 18).toString()) }
    var maxAge by remember(key) { mutableStateOf((existing?.maxAge ?: 35).toString()) }
    var minExp by remember(key) { mutableStateOf(existing?.minExperience?.let(::num) ?: "0") }
    var prefExp by remember(key) { mutableStateOf(existing?.preferredExperience?.let(::num) ?: "3") }
    var minEdu by remember(key) { mutableIntStateOf(existing?.minEducation ?: 2) }
    var certificates by remember(key) { mutableStateOf(existing?.requiredCertificates.orEmpty().joinToString(", ")) }
    var skills by remember(key) { mutableStateOf(existing?.skills.orEmpty().joinToString(", ")) }
    var maxKm by remember(key) { mutableStateOf((existing?.maxDistanceKm ?: 30).toString()) }
    var weights by remember(key) { mutableStateOf(existing?.weights ?: Weights()) }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var locating by remember { mutableStateOf(false) }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted.values.any { it }) {
            locating = true
            scope.launch {
                val p = currentLocation(context)
                if (p != null) { lat = p.lat; lng = p.lng; if (location.isBlank()) location = p.label }
                else error = "Couldn't get your location. Turn on location services and try again."
                locating = false
            }
        } else error = "Location permission denied"
    }

    fun submit() {
        val pos = positions.toIntOrNull()
        val sMin = salaryMin.replace(",", "").toDoubleOrNull() ?: 0.0
        val sMax = salaryMax.replace(",", "").toDoubleOrNull() ?: 0.0
        val aMin = minAge.toIntOrNull() ?: 0
        val aMax = maxAge.toIntOrNull() ?: 0
        val eMin = minExp.toDoubleOrNull() ?: -1.0
        error = when {
            title.trim().length < 5 -> "Give the job a clear title (at least 5 characters)"
            department.isBlank() -> "Enter the ministry or department"
            description.trim().length < 20 -> "Describe the job in at least 20 characters"
            pos == null || pos < 1 -> "Enter how many people you need"
            sMax > 0 && sMin > sMax -> "Minimum salary is higher than the maximum"
            aMax in 1 until aMin -> "Minimum age is higher than the maximum"
            eMin < 0 -> "Enter the minimum years of experience (0 if none)"
            weights.total == 0 -> "Give at least one factor some weight"
            workType != "Remote" && location.isBlank() -> "Add where the job is"
            else -> null
        }
        if (error != null) return
        val data = mapOf(
            "title" to title.trim(), "department" to department.trim(), "description" to description.trim(),
            "positions" to pos, "county" to county, "location" to location.trim(), "latitude" to lat, "longitude" to lng,
            "workType" to workType, "salaryMin" to sMin, "salaryMax" to sMax,
            "minAge" to aMin, "maxAge" to aMax, "minExperience" to eMin,
            "preferredExperience" to (prefExp.toDoubleOrNull() ?: 3.0).coerceAtLeast(eMin),
            "minEducation" to minEdu, "requiredCertificates" to certificates.splitSkills(),
            "skills" to skills.splitSkills(), "maxDistanceKm" to (maxKm.toIntOrNull() ?: 30),
            "weights" to weights.toMap(), "postedByName" to (staff?.name ?: ""),
        )
        saving = true
        scope.launch {
            runCatching {
                if (existing != null) { GovRepo.updateGovJob(existing.id, data); existing.id }
                else GovRepo.postGovJob(data)
            }.onSuccess { id -> nav.back(); if (existing == null) nav.govJob(id) }
                .onFailure { error = it.message ?: "Couldn't save the job"; saving = false }
        }
    }

    Scaffold(
        topBar = { AppTopBar(if (existing != null) "Edit job" else "Post a government job", nav::back) },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                PrimaryButton(if (existing != null) "Save changes" else "Publish job", ::submit,
                    Modifier.navigationBarsPadding().padding(16.dp), loading = saving, icon = Icons.Outlined.Publish)
            }
        }
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(16.dp)) {
            ErrorBanner(error)
            FormSection("The job")
            AppTextField(title, { title = it; error = null }, "Job title", placeholder = "e.g. Driver — County Water Department")
            Spacer(Modifier.height(12.dp))
            AppTextField(department, { department = it; error = null }, "Ministry / department", leadingIcon = Icons.Outlined.AccountBalance)
            Spacer(Modifier.height(12.dp))
            AppTextField(description, { description = it; error = null }, "Description", minLines = 5, singleLine = false,
                placeholder = "Duties, working hours, contract length…")
            Spacer(Modifier.height(12.dp))
            AppTextField(positions, { positions = it.filter(Char::isDigit) }, "Number of positions", keyboardType = KeyboardType.Number, leadingIcon = Icons.Outlined.Groups)

            FormSection("Where")
            SegmentedTabs(listOf("On-site", "Hybrid", "Remote"), workType, { workType = it })
            Spacer(Modifier.height(12.dp))
            CountyPicker(county, { county = it }, allowNational = true)
            Spacer(Modifier.height(12.dp))
            AppTextField(location, { location = it; error = null }, "Town or ward", placeholder = "e.g. Kondele, Kisumu", leadingIcon = Icons.Outlined.Place)
            TextButton(onClick = {
                permission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            }, enabled = !locating) {
                if (locating) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp) else Icon(Icons.Outlined.MyLocation, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (lat != 0.0) "Pinned — update to my current location" else "Pin the job at my current location (used for distance)")
            }

            FormSection("Pay (KES per month)")
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AppTextField(salaryMin, { salaryMin = it.filter { c -> c.isDigit() } }, "From", Modifier.weight(1f), keyboardType = KeyboardType.Number)
                AppTextField(salaryMax, { salaryMax = it.filter { c -> c.isDigit() } }, "To", Modifier.weight(1f), keyboardType = KeyboardType.Number)
            }

            FormSection("Must-haves")
            Text("Anyone who doesn't meet these is not ranked at all.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AppTextField(minAge, { minAge = it.filter(Char::isDigit) }, "Min age", Modifier.weight(1f), keyboardType = KeyboardType.Number)
                AppTextField(maxAge, { maxAge = it.filter(Char::isDigit) }, "Max age", Modifier.weight(1f), keyboardType = KeyboardType.Number, supporting = "0 = no limit")
            }
            Spacer(Modifier.height(4.dp))
            AppTextField(minExp, { minExp = it.filter { c -> c.isDigit() || c == '.' } }, "Minimum years of experience", keyboardType = KeyboardType.Decimal)
            Spacer(Modifier.height(12.dp))
            ChoicePicker("Minimum education", EducationLevels, EducationLevels[minEdu], { minEdu = EducationLevels.indexOf(it).coerceAtLeast(0) })
            Spacer(Modifier.height(12.dp))
            AppTextField(certificates, { certificates = it }, "Required licences / certificates", placeholder = "Driving licence BCE, Good conduct certificate",
                supporting = "Separate with commas. Leave empty if none.")
            if (certificates.splitSkills().isNotEmpty()) SkillChips(certificates.splitSkills())

            FormSection("Skills to look for")
            AppTextField(skills, { skills = it }, "Skills", placeholder = "Driving, First aid, Vehicle maintenance", supporting = "These earn points; they are not must-haves.")
            if (skills.splitSkills().isNotEmpty()) SkillChips(skills.splitSkills())

            FormSection("How to rank (Usawa weights)")
            Text(
                "Decide how much each factor counts. The same weights are applied to every candidate, and every score shows its reasons.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            WeightSlider("Skills", weights.skills, weights.share(weights.skills)) { weights = weights.copy(skills = it) }
            WeightSlider("Experience", weights.experience, weights.share(weights.experience)) { weights = weights.copy(experience = it) }
            WeightSlider("Education", weights.education, weights.share(weights.education)) { weights = weights.copy(education = it) }
            WeightSlider("Salary fit", weights.salary, weights.share(weights.salary)) { weights = weights.copy(salary = it) }
            WeightSlider("Distance", weights.distance, weights.share(weights.distance)) { weights = weights.copy(distance = it) }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AppTextField(prefExp, { prefExp = it.filter { c -> c.isDigit() || c == '.' } }, "Full points at (years)", Modifier.weight(1f),
                    keyboardType = KeyboardType.Decimal, supporting = "Experience")
                AppTextField(maxKm, { maxKm = it.filter(Char::isDigit) }, "Zero points beyond (km)", Modifier.weight(1f),
                    keyboardType = KeyboardType.Number, supporting = "Distance")
            }
            InfoBanner("Salary fit never rewards asking for less: anyone within your pay range gets full points.")
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun WeightSlider(label: String, value: Int, share: Int, onChange: (Int) -> Unit) {
    Column(Modifier.padding(vertical = 2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Text("$share%", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        }
        Slider(value = value.toFloat(), onValueChange = { onChange((it / 5).toInt() * 5) }, valueRange = 0f..100f, steps = 19)
    }
}

// ── Job detail: ranking → shortlist → interview → outcomes ──────────────────

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GovJobDetailScreen(jobId: String, app: AppViewModel, nav: Nav) {
    val scope = rememberCoroutineScope()
    val staff by app.staff.collectAsState()
    val job by remember(jobId) { GovRepo.observeGovJob(jobId).catch { emit(null) } }.collectAsState(initial = null)
    val ranking by remember(jobId) { GovRepo.observeRanking(jobId).catch { emit(null) } }.collectAsState(initial = null)
    val shortlist by remember(jobId) { GovRepo.observeShortlist(jobId).catch { emit(emptyList()) } }.collectAsState(initial = emptyList())
    val audit by remember(jobId) { GovRepo.observeAudit(jobId).catch { emit(emptyList()) } }.collectAsState(initial = emptyList())
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var confirmClose by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(message) { message?.let { snackbar.showSnackbar(it); message = null } }

    val j = job
    if (j == null) {
        Scaffold(topBar = { AppTopBar("Job", nav::back) }) { pad -> Box(Modifier.padding(pad)) { LoadingBox() } }
        return
    }
    val canManage = staff?.isAdmin == true || j.postedBy == staff?.uid

    fun act(label: String, block: suspend () -> Unit) {
        busy = true
        scope.launch {
            runCatching { block() }.onSuccess { if (label.isNotBlank()) message = label }.onFailure { message = it.message }
            busy = false
        }
    }

    Scaffold(
        topBar = {
            AppTopBar(j.title, nav::back, subtitle = j.department) {
                if (canManage && j.isOpen) IconButton(onClick = { nav.govPost(j.id) }) { Icon(Icons.Outlined.Edit, "Edit job") }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { JobSummaryCard(j) }
            if (!canManage) item { InfoBanner("Only the officer who posted this job and administrators can see its candidates.") }
            if (canManage) {
                when (j.status) {
                    GovJobStatus.OPEN -> item {
                        RankingSection(j, ranking, busy,
                            onRank = { act("") { val (e, t) = GovRepo.rankCandidates(j.id); message = "$e of $t youth meet the must-haves" } },
                            onConfirm = { ids, reasons -> act("Shortlist confirmed. Candidates are being notified by SMS.") { GovRepo.confirmShortlist(j.id, ids, reasons) } },
                        )
                    }
                    GovJobStatus.CLOSED -> item { InfoBanner("This job is closed.") }
                    else -> {
                        item { InterviewSection(j, busy) { iv -> act("Interview scheduled. Candidates are being notified by SMS.") { GovRepo.scheduleInterview(j.id, iv) } } }
                        item { SectionHeader("Shortlist (${shortlist.size})") }
                        items(shortlist, key = { it.cvId }) { e ->
                            ShortlistCard(e, j) { outcome, note -> act("Saved: ${Outcomes.label(outcome)}") { GovRepo.recordOutcome(j.id, e.cvId, outcome, note) } }
                        }
                    }
                }
                item { AuditSection(audit) }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (j.status != GovJobStatus.CLOSED && j.status != GovJobStatus.FILLED) {
                            OutlinedButton(onClick = { confirmClose = true }, Modifier.weight(1f)) { Text("Close job") }
                        }
                        if (j.isOpen) {
                            OutlinedButton(onClick = { confirmDelete = true }, Modifier.weight(1f),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Delete") }
                        }
                    }
                }
            }
        }
    }

    if (confirmClose) AlertDialog(
        onDismissRequest = { confirmClose = false },
        title = { Text("Close this job?") },
        text = { Text("No more matching or outcomes can be recorded. The shortlist and audit log are kept.") },
        confirmButton = { Button(onClick = { confirmClose = false; act("Job closed") { GovRepo.closeGovJob(j.id) } }) { Text("Close job") } },
        dismissButton = { TextButton(onClick = { confirmClose = false }) { Text("Cancel") } },
    )
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Delete this job?") },
        text = { Text("The job is removed. You can only delete a job before its shortlist is confirmed.") },
        confirmButton = {
            Button(onClick = { confirmDelete = false; scope.launch { runCatching { GovRepo.deleteGovJob(j.id) }.onSuccess { nav.back() }.onFailure { message = it.message } } },
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) { Text("Delete") }
        },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun JobSummaryCard(j: GovJob) {
    AppCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GovStatusPill(j.status)
            Spacer(Modifier.width(8.dp))
            Text("${j.positions} position${if (j.positions == 1) "" else "s"}", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.weight(1f))
            if (j.postedAt > 0) Text(timeAgo(j.postedAt), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(10.dp))
        MetaItem(Icons.Outlined.Place, listOf(j.location, j.county.ifBlank { "National" }).filter { it.isNotBlank() }.joinToString(", ") + " · ${j.workType}")
        Spacer(Modifier.height(4.dp))
        MetaItem(Icons.Outlined.Payments, j.salaryText)
        if (j.description.isNotBlank()) {
            Spacer(Modifier.height(10.dp))
            Text(j.description, style = MaterialTheme.typography.bodyMedium)
        }
        Spacer(Modifier.height(12.dp))
        Text("Must-haves", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(4.dp))
        val must = buildList {
            if (j.minAge > 0 || j.maxAge > 0) add("Age ${if (j.minAge > 0) j.minAge else "any"}–${if (j.maxAge > 0) j.maxAge else "any"}")
            if (j.minExperience > 0) add("${num(j.minExperience)}+ yrs experience")
            add("${EducationLevels.getOrElse(j.minEducation) { "None" }} or higher")
            addAll(j.requiredCertificates)
        }
        SkillChips(must)
        if (j.skills.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text("Skills that earn points", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(4.dp))
            SkillChips(j.skills)
        }
        Spacer(Modifier.height(10.dp))
        Text("Weights", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(4.dp))
        val w = j.weights
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("Skills" to w.skills, "Experience" to w.experience, "Education" to w.education, "Salary" to w.salary, "Distance" to w.distance)
                .filter { it.second > 0 }.forEach { (l, v) -> Pill("$l ${w.share(v)}%") }
        }
    }
}

@Composable
private fun RankingSection(
    j: GovJob,
    ranking: Ranking?,
    busy: Boolean,
    onRank: () -> Unit,
    onConfirm: (List<String>, Map<String, String>) -> Unit,
) {
    val candidates = ranking?.candidates.orEmpty()
    val defaultN = remember(ranking?.rankedAt) { minOf(candidates.size, maxOf(j.positions * 3, 5)) }
    var n by remember(ranking?.rankedAt) { mutableIntStateOf(defaultN) }
    var selected by remember(ranking?.rankedAt) { mutableStateOf(candidates.take(defaultN).map { it.cvId }.toSet()) }
    var reasons by remember(ranking?.rankedAt) { mutableStateOf(mapOf<String, String>()) }
    var confirm by remember { mutableStateOf(false) }

    val worst = candidates.filter { it.cvId in selected }.maxOfOrNull { it.rank } ?: 0
    val needReason = candidates.filter { it.rank < worst && it.cvId !in selected }
    val missing = needReason.filter { (reasons[it.cvId] ?: "").trim().length < 5 }
    val stale = ranking != null && j.rankedAt > 0 && ranking.rankedAt < j.rankedAt

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AppCard {
            Text("Step 1 · Match", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(
                if (ranking == null) "Rank every registered youth against this job's must-haves and weights."
                else "Last run ${timeAgo(ranking.rankedAt)}: ${ranking.eligible} of ${ranking.total} youth meet the must-haves. Run again after editing the job or when new youth register.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (ranking != null && ranking.failedCounts.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text("Why others didn't qualify", style = MaterialTheme.typography.labelLarge)
                ranking.failedCounts.entries.sortedByDescending { it.value }.take(5).forEach { (k, v) ->
                    Text("• $k: $v", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(12.dp))
            PrimaryButton(if (ranking == null) "Run matching" else "Run matching again", onRank, loading = busy, icon = Icons.Outlined.Sort)
            if (stale) { Spacer(Modifier.height(8.dp)); InfoBanner("Showing the previous ranking while the new one loads.") }
        }

        if (ranking != null && candidates.isNotEmpty()) {
            AppCard {
                Text("Step 2 · Shortlist", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text("Names stay hidden until you confirm. Pick how many to shortlist; the top ones are selected for you.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Best", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.width(8.dp))
                    FilledTonalIconButton(onClick = { if (n > 1) { n--; selected = candidates.take(n).map { it.cvId }.toSet(); reasons = emptyMap() } }) { Icon(Icons.Filled.Remove, "Fewer") }
                    Text("$n", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 12.dp))
                    FilledTonalIconButton(onClick = { if (n < candidates.size) { n++; selected = candidates.take(n).map { it.cvId }.toSet(); reasons = emptyMap() } }) { Icon(Icons.Filled.Add, "More") }
                    Spacer(Modifier.width(8.dp))
                    Text("of ${candidates.size}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (needReason.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text("You skipped ${needReason.size} higher-ranked candidate${if (needReason.size == 1) "" else "s"}. Give a reason for each; it goes in the audit log.",
                        style = MaterialTheme.typography.bodySmall, color = Sunset)
                }
            }
            candidates.take(maxOf(n + 15, 25)).forEach { c ->
                val isSel = c.cvId in selected
                CandidateRow(
                    c, isSel,
                    needsReason = c in needReason,
                    reason = reasons[c.cvId].orEmpty(),
                    onReason = { reasons = reasons + (c.cvId to it) },
                    onToggle = { selected = if (isSel) selected - c.cvId else selected + c.cvId },
                )
            }
            PrimaryButton(
                "Confirm shortlist of ${selected.size}", { confirm = true },
                enabled = selected.isNotEmpty() && missing.isEmpty(), loading = busy, icon = Icons.Outlined.HowToReg,
            )
            if (missing.isNotEmpty()) Text("Add a reason (at least 5 characters) for: ${missing.joinToString { "#${it.rank}" }}",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        } else if (ranking != null) {
            EmptyState(Icons.Outlined.PersonSearch, "Nobody meets the must-haves yet",
                "Check the reasons above. You can relax a must-have by editing the job, or wait for more youth to register.")
        }
    }

    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Confirm shortlist?") },
        text = {
            Text("${selected.size} candidate${if (selected.size == 1) "" else "s"} will be told by SMS that they are shortlisted, and you'll see their names and phone numbers. " +
                "The ranking is then locked.")
        },
        confirmButton = {
            Button(onClick = {
                confirm = false
                onConfirm(candidates.filter { it.cvId in selected }.map { it.cvId }, needReason.associate { it.cvId to (reasons[it.cvId] ?: "").trim() })
            }) { Text("Confirm and notify") }
        },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CandidateRow(
    c: RankedCandidate,
    selected: Boolean,
    needsReason: Boolean,
    reason: String,
    onReason: (String) -> Unit,
    onToggle: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    AppCard(onClick = { open = !open }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(40.dp).clip(RoundedCornerShape(12.dp))
                    .background(if (c.rank <= 3) Gold.copy(alpha = 0.2f) else MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) { Text("#${c.rank}", fontWeight = FontWeight.Bold) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Candidate ${c.cvId.takeLast(5).uppercase()}", style = MaterialTheme.typography.titleSmall)
                Text("${c.ageBand} yrs · ${c.education} · ${num(c.experienceYears)} yrs exp", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(listOf(c.ward, c.county).filter { it.isNotBlank() }.joinToString(", "), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("%.1f".format(c.score), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
                Text("points", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Checkbox(selected, { onToggle() })
        }
        AnimatedVisibility(open) {
            Column(Modifier.padding(top = 10.dp)) {
                c.parts.filter { it.max > 0 }.forEach { p ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(p.label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.width(90.dp))
                        LinearProgressIndicator(
                            progress = { if (p.max > 0) (p.points / p.max).toFloat().coerceIn(0f, 1f) else 0f },
                            modifier = Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(3.dp)),
                        )
                        Text(" ${"%.1f".format(p.points)}/${"%.0f".format(p.max)}", style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(72.dp))
                    }
                    Text(p.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(6.dp))
                }
                if (c.matchedSkills.isNotEmpty() || c.certificates.isNotEmpty()) SkillChips((c.matchedSkills + c.certificates).distinct())
            }
        }
        if (needsReason) {
            Spacer(Modifier.height(8.dp))
            AppTextField(reason, onReason, "Why skip #${c.rank}?", placeholder = "e.g. Failed the medical check last month")
        }
    }
}

@Composable
private fun InterviewSection(j: GovJob, busy: Boolean, onSchedule: (Interview) -> Unit) {
    var editing by remember { mutableStateOf(false) }
    val iv = j.interview
    AppCard {
        Text("Step 3 · Interview", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(6.dp))
        if (iv == null) {
            Text("Set the date, venue and what candidates must bring. Everyone on the shortlist gets an SMS.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            MetaItem(Icons.Outlined.Event, "${iv.date} at ${iv.time}")
            Spacer(Modifier.height(4.dp))
            MetaItem(Icons.Outlined.Place, iv.venue)
            if (iv.contactPhone.isNotBlank()) { Spacer(Modifier.height(4.dp)); MetaItem(Icons.Outlined.Phone, iv.contactPhone) }
            if (iv.requirements.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text("Bring", style = MaterialTheme.typography.labelLarge)
                SkillChips(iv.requirements)
            }
            if (iv.notes.isNotBlank()) { Spacer(Modifier.height(8.dp)); Text(iv.notes, style = MaterialTheme.typography.bodySmall) }
        }
        if (j.status != GovJobStatus.FILLED) {
            Spacer(Modifier.height(12.dp))
            PrimaryButton(if (iv == null) "Schedule interview" else "Change and re-send", { editing = true }, loading = busy, icon = Icons.Outlined.EventAvailable)
        }
    }
    if (editing) {
        var date by remember { mutableStateOf(iv?.date.orEmpty()) }
        var time by remember { mutableStateOf(iv?.time.orEmpty()) }
        var venue by remember { mutableStateOf(iv?.venue.orEmpty()) }
        var bring by remember { mutableStateOf(iv?.requirements?.joinToString(", ") ?: "National ID, Academic certificates, CV") }
        var contact by remember { mutableStateOf(iv?.contactPhone.orEmpty()) }
        var notes by remember { mutableStateOf(iv?.notes.orEmpty()) }
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text("Interview details") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    AppTextField(date, { date = it }, "Date", placeholder = "e.g. Mon 15 Dec 2026", leadingIcon = Icons.Outlined.Event)
                    Spacer(Modifier.height(8.dp))
                    AppTextField(time, { time = it }, "Time", placeholder = "e.g. 9:00 AM", leadingIcon = Icons.Outlined.Schedule)
                    Spacer(Modifier.height(8.dp))
                    AppTextField(venue, { venue = it }, "Venue", placeholder = "e.g. County HQ, Room 4", leadingIcon = Icons.Outlined.Place)
                    Spacer(Modifier.height(8.dp))
                    AppTextField(bring, { bring = it }, "What to bring / present", singleLine = false, minLines = 2, supporting = "Separate with commas")
                    Spacer(Modifier.height(8.dp))
                    AppTextField(contact, { contact = it }, "Contact phone (optional)", keyboardType = KeyboardType.Phone, leadingIcon = Icons.Outlined.Phone)
                    Spacer(Modifier.height(8.dp))
                    AppTextField(notes, { notes = it }, "Notes (optional)", singleLine = false, minLines = 2, supporting = "Shown in the app, not sent by SMS")
                }
            },
            confirmButton = {
                Button(onClick = {
                    editing = false
                    onSchedule(Interview(date.trim(), time.trim(), venue.trim(), bring.splitSkills(), notes.trim(), contact.trim()))
                }, enabled = date.isNotBlank() && time.isNotBlank() && venue.isNotBlank()) { Text("Save and send SMS") }
            },
            dismissButton = { TextButton(onClick = { editing = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ShortlistCard(e: ShortlistEntry, j: GovJob, onOutcome: (String, String) -> Unit) {
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<String?>(null) }
    AppCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Avatar("", e.name, 44.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(e.name, style = MaterialTheme.typography.titleSmall)
                Text("#${e.rank} · ${"%.1f".format(e.score)} pts · ${e.gender.ifBlank { "—" }} · ${e.ageBand}",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(listOf(e.ward, e.county).filter { it.isNotBlank() }.joinToString(", "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = { runCatching { context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:${e.phone}"))) } }) {
                Icon(Icons.Outlined.Call, "Call ${e.name}", tint = MaterialTheme.colorScheme.primary)
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            val color = when (e.status) { "hired" -> Success; "not_selected", "no_show", "withdrew" -> MaterialTheme.colorScheme.error; else -> MaterialTheme.colorScheme.primary }
            Pill(Outcomes.label(e.status), container = color.copy(alpha = 0.12f), content = color)
            Spacer(Modifier.weight(1f))
            if (j.status != GovJobStatus.CLOSED) Box {
                TextButton(onClick = { menu = true }) { Text("Update"); Icon(Icons.Filled.ArrowDropDown, null) }
                DropdownMenu(menu, { menu = false }) {
                    Outcomes.all.filter { it != e.status }.forEach { o ->
                        DropdownMenuItem({ Text(Outcomes.label(o)) }, { menu = false; pending = o })
                    }
                }
            }
        }
        if (e.note.isNotBlank()) Text(e.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    pending?.let { o ->
        var note by remember(o) { mutableStateOf("") }
        val sms = o == "hired" || o == "not_selected"
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("${e.name}: ${Outcomes.label(o)}") },
            text = {
                Column {
                    if (sms) Text(if (o == "hired") "${e.name} will get an SMS saying they were selected." else "${e.name} will get a polite SMS saying they were not selected.",
                        style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(8.dp))
                    AppTextField(note, { note = it }, "Note (optional)", placeholder = "Kept in the audit log")
                }
            },
            confirmButton = { Button(onClick = { pending = null; onOutcome(o, note.trim()) }) { Text(if (sms) "Save and send SMS" else "Save") } },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun AuditSection(entries: List<AuditEntry>) {
    var open by remember { mutableStateOf(false) }
    AppCard(onClick = { open = !open }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.History, null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(10.dp))
            Text("Audit log (${entries.size})", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Icon(if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null)
        }
        AnimatedVisibility(open) {
            Column(Modifier.padding(top = 8.dp)) {
                if (entries.isEmpty()) Text("Nothing yet.", style = MaterialTheme.typography.bodySmall)
                entries.forEach { a ->
                    Column(Modifier.fillMaxWidth().clickable { }.padding(vertical = 6.dp)) {
                        Text("${a.label} · ${a.byName.ifBlank { "Staff" }}", style = MaterialTheme.typography.labelLarge)
                        if (a.details.isNotBlank()) Text(a.details, style = MaterialTheme.typography.bodySmall)
                        Text(timeAgo(a.at), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    HorizontalDivider()
                }
            }
        }
    }
}
