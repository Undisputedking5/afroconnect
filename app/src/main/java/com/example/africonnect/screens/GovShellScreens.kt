package com.example.africonnect.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.africonnect.data.GovRepo
import com.example.africonnect.model.*
import com.example.africonnect.navigation.Nav
import com.example.africonnect.ui.components.*
import com.example.africonnect.ui.theme.Sunset
import com.example.africonnect.util.timeAgo
import com.example.africonnect.viewmodel.AppViewModel
import kotlinx.coroutines.launch

private data class GovTab(val label: String, val icon: ImageVector, val selectedIcon: ImageVector)

/** Workspace for approved government staff. Tabs depend on the staff role. */
@Composable
fun GovShell(staff: StaffRecord, me: UserProfile, app: AppViewModel, nav: Nav) {
    val jobsTab = GovTab("Jobs", Icons.Outlined.Work, Icons.Filled.Work)
    val registerTab = GovTab("Register", Icons.Outlined.PersonAdd, Icons.Filled.PersonAdd)
    val staffTab = GovTab("Staff", Icons.Outlined.Badge, Icons.Filled.Badge)
    val mapTab = GovTab("Map", Icons.Outlined.Map, Icons.Filled.Map)
    val reportsTab = GovTab("Reports", Icons.Outlined.Insights, Icons.Filled.Insights)
    val accountTab = GovTab("Account", Icons.Outlined.Person, Icons.Filled.Person)
    val tabs = when (staff.role) {
        StaffRoles.OFFICER -> listOf(registerTab, mapTab, reportsTab, accountTab)
        StaffRoles.ADMIN -> listOf(jobsTab, staffTab, mapTab, reportsTab, accountTab)
        else -> listOf(jobsTab, mapTab, reportsTab, accountTab)
    }
    var selected by rememberSaveable(staff.role) { mutableIntStateOf(0) }
    BackHandler(enabled = selected != 0) { selected = 0 }
    val requests by remember(staff.isAdmin) {
        if (staff.isAdmin) GovRepo.observeStaffRequests() else kotlinx.coroutines.flow.flowOf(emptyList())
    }.collectAsState(initial = emptyList())

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface, tonalElevation = 0.dp) {
                tabs.forEachIndexed { i, tab ->
                    NavigationBarItem(
                        selected = selected == i,
                        onClick = { selected = i },
                        icon = {
                            BadgedBox(badge = {
                                if (tab == staffTab && requests.isNotEmpty()) Badge(containerColor = Sunset) { Text("${requests.size}") }
                            }) { Icon(if (selected == i) tab.selectedIcon else tab.icon, tab.label) }
                        },
                        label = { Text(tab.label) },
                        colors = NavigationBarItemDefaults.colors(
                            indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedIconColor = MaterialTheme.colorScheme.primary,
                            selectedTextColor = MaterialTheme.colorScheme.primary,
                        )
                    )
                }
            }
        }
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            Crossfade(targetState = tabs.getOrElse(selected) { tabs.first() }, animationSpec = tween(200), label = "govtab") { tab ->
                when (tab) {
                    jobsTab -> GovJobsScreen(staff, app, nav)
                    registerTab -> OfficerHomeScreen(staff, app, nav)
                    staffTab -> StaffAdminScreen(requests)
                    mapTab -> GovMapScreen(staff, app, nav)
                    reportsTab -> GovReportsScreen(staff)
                    else -> StaffAccountScreen(staff, me, app, nav)
                }
            }
        }
    }
}

// ── Waiting for approval ────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StaffPendingScreen(me: UserProfile, app: AppViewModel) {
    val scope = rememberCoroutineScope()
    val request by app.staffRequest.collectAsState()
    var department by remember { mutableStateOf("") }
    var county by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf(me.phone) }
    var role by remember { mutableStateOf(StaffRoles.EMPLOYER) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).imePadding().padding(24.dp)) {
        BrandMark()
        Spacer(Modifier.height(24.dp))
        val r = request
        if (r != null) {
            EmptyState(
                Icons.Outlined.HourglassTop, "Waiting for approval",
                "Your request to join as ${StaffRoles.label(r.requestedRole).lowercase()} for ${r.department.ifBlank { "your office" }} " +
                    "(${r.county.ifBlank { "national" }}) was sent ${timeAgo(r.requestedAt)}. An administrator must approve it before you can post jobs or register youth."
            )
            OutlinedButton(onClick = { scope.launch { runCatching { GovRepo.rejectStaffRequest(me.uid) } } }, Modifier.fillMaxWidth()) {
                Text("Withdraw and edit my request")
            }
        } else {
            Text("Request government staff access", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(6.dp))
            Text(
                "Tell us where you work. An administrator checks every request, so only real government staff can post jobs or see candidates.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(16.dp))
            ErrorBanner(error)
            Text("I will…", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(8.dp))
            SegmentedTabs(listOf("Post jobs", "Register youth"), if (role == StaffRoles.EMPLOYER) "Post jobs" else "Register youth", {
                role = if (it == "Post jobs") StaffRoles.EMPLOYER else StaffRoles.OFFICER
            })
            Spacer(Modifier.height(12.dp))
            AppTextField(department, { department = it; error = null }, "Ministry, department or county office",
                placeholder = "e.g. County Government of Kisumu — Water Department", leadingIcon = Icons.Outlined.AccountBalance)
            Spacer(Modifier.height(12.dp))
            CountyPicker(county, { county = it }, allowNational = true)
            Spacer(Modifier.height(12.dp))
            AppTextField(phone, { phone = it }, "Work phone", leadingIcon = Icons.Outlined.Phone, keyboardType = KeyboardType.Phone)
            Spacer(Modifier.height(20.dp))
            PrimaryButton("Send request", {
                error = when {
                    department.trim().length < 3 -> "Enter your ministry, department or office"
                    else -> null
                }
                if (error == null) {
                    saving = true
                    scope.launch {
                        runCatching { GovRepo.requestStaffAccess(me, department, county, phone, role) }
                            .onFailure { error = it.message }
                        saving = false
                    }
                }
            }, loading = saving)
        }
        Spacer(Modifier.height(8.dp))
        TextButton(onClick = app::logout, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("Log out") }
    }
}

/** County dropdown. "National" is stored as an empty string. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CountyPicker(value: String, onChange: (String) -> Unit, allowNational: Boolean = false, label: String = "County", modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    val display = value.ifBlank { if (allowNational) "National (all counties)" else "" }
    ExposedDropdownMenuBox(open, { open = it }, modifier) {
        OutlinedTextField(
            display, {}, readOnly = true, label = { Text(label) },
            leadingIcon = { Icon(Icons.Outlined.Place, null) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) },
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth()
        )
        ExposedDropdownMenu(open, { open = false }) {
            if (allowNational) DropdownMenuItem({ Text("National (all counties)") }, { onChange(""); open = false })
            Counties.forEach { c -> DropdownMenuItem({ Text(c) }, { onChange(c); open = false }) }
        }
    }
}

/** Generic single-choice dropdown. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChoicePicker(label: String, options: List<String>, selected: String, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(open, { open = it }, modifier) {
        OutlinedTextField(
            selected, {}, readOnly = true, label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) },
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth()
        )
        ExposedDropdownMenu(open, { open = false }) {
            options.forEach { o -> DropdownMenuItem({ Text(o) }, { onChange(o); open = false }) }
        }
    }
}

// ── Account ─────────────────────────────────────────────────────────────────

@Composable
fun StaffAccountScreen(staff: StaffRecord, me: UserProfile, app: AppViewModel, nav: Nav) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        AppTopBar("Account")
        Column(Modifier.padding(horizontal = 16.dp)) {
            AppCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Avatar(me.avatarUrl, staff.name.ifBlank { me.displayName }, 56.dp)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(staff.name.ifBlank { me.displayName }, style = MaterialTheme.typography.titleMedium)
                        Text(me.email, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(6.dp))
                        Pill(StaffRoles.label(staff.role), container = MaterialTheme.colorScheme.primaryContainer, content = MaterialTheme.colorScheme.onPrimaryContainer, icon = Icons.Outlined.VerifiedUser)
                    }
                }
                Spacer(Modifier.height(14.dp))
                MetaItem(Icons.Outlined.AccountBalance, staff.department.ifBlank { "No department set" })
                Spacer(Modifier.height(6.dp))
                MetaItem(Icons.Outlined.Place, staff.county.ifBlank { "National" })
            }
            Spacer(Modifier.height(16.dp))
            AppCard(onClick = nav::settings) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Settings, null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Settings", style = MaterialTheme.typography.titleSmall)
                        Text("Theme, password, delete account", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            InfoBanner("Your role is set by an administrator. To change your department or role, ask them to update it.")
            Spacer(Modifier.height(12.dp))
            OutlinedButton(onClick = app::logout, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.AutoMirrored.Outlined.Logout, null); Spacer(Modifier.width(8.dp)); Text("Log out")
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

// ── Admin: approve staff ────────────────────────────────────────────────────

@Composable
fun StaffAdminScreen(requests: List<StaffRequest>) {
    val scope = rememberCoroutineScope()
    val staff by remember { GovRepo.observeAllStaff() }.collectAsState(initial = emptyList())
    var approving by remember { mutableStateOf<StaffRequest?>(null) }
    var revoking by remember { mutableStateOf<StaffRecord?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(message) { message?.let { snackbar.showSnackbar(it); message = null } }

    Scaffold(topBar = { AppTopBar("Staff", subtitle = "${staff.size} approved · ${requests.size} waiting") }, snackbarHost = { SnackbarHost(snackbar) }, contentWindowInsets = WindowInsets(0)) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { SectionHeader("Waiting for approval") }
            if (requests.isEmpty()) item {
                Text("No requests right now.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
            items(requests, key = { "r" + it.uid }) { r ->
                AppCard {
                    Text(r.name.ifBlank { r.email }, style = MaterialTheme.typography.titleSmall)
                    Text(r.email, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    MetaItem(Icons.Outlined.AccountBalance, r.department.ifBlank { "—" })
                    MetaItem(Icons.Outlined.Place, r.county.ifBlank { "National" })
                    if (r.phone.isNotBlank()) MetaItem(Icons.Outlined.Phone, r.phone)
                    MetaItem(Icons.Outlined.Badge, "Asked to be: ${StaffRoles.label(r.requestedRole)}")
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { approving = r }, Modifier.weight(1f)) { Text("Approve…") }
                        OutlinedButton(onClick = {
                            scope.launch { runCatching { GovRepo.rejectStaffRequest(r.uid) }.onSuccess { message = "Request declined" }.onFailure { message = it.message } }
                        }, Modifier.weight(1f)) { Text("Decline") }
                    }
                }
            }
            item { Spacer(Modifier.height(8.dp)); SectionHeader("Approved staff") }
            items(staff, key = { "s" + it.uid }) { s ->
                AppCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(s.name.ifBlank { s.email.ifBlank { s.uid } }, style = MaterialTheme.typography.titleSmall)
                            Text("${StaffRoles.label(s.role)} · ${s.department.ifBlank { "—" }} · ${s.county.ifBlank { "National" }}",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton(onClick = { revoking = s }) { Text("Remove") }
                    }
                }
            }
        }
    }

    approving?.let { r ->
        var role by remember(r.uid) { mutableStateOf(r.requestedRole.takeIf { it in StaffRoles.all } ?: StaffRoles.EMPLOYER) }
        var department by remember(r.uid) { mutableStateOf(r.department) }
        var county by remember(r.uid) { mutableStateOf(r.county) }
        AlertDialog(
            onDismissRequest = { approving = null },
            title = { Text("Approve ${r.name.ifBlank { r.email }}") },
            text = {
                Column {
                    ChoicePicker("Role", StaffRoles.all.map(StaffRoles::label), StaffRoles.label(role), { label ->
                        role = StaffRoles.all.first { StaffRoles.label(it) == label }
                    })
                    Spacer(Modifier.height(10.dp))
                    AppTextField(department, { department = it }, "Department")
                    Spacer(Modifier.height(10.dp))
                    CountyPicker(county, { county = it }, allowNational = true)
                    if (role == StaffRoles.ADMIN) {
                        Spacer(Modifier.height(8.dp))
                        Text("Administrators can approve staff and see every job's shortlist.", style = MaterialTheme.typography.bodySmall, color = Sunset)
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val req = r
                    approving = null
                    scope.launch {
                        runCatching { GovRepo.approveStaff(req, role, department, county) }
                            .onSuccess { message = "${req.name.ifBlank { req.email }} approved" }
                            .onFailure { message = it.message }
                    }
                }) { Text("Approve") }
            },
            dismissButton = { TextButton(onClick = { approving = null }) { Text("Cancel") } }
        )
    }

    revoking?.let { s ->
        AlertDialog(
            onDismissRequest = { revoking = null },
            title = { Text("Remove ${s.name.ifBlank { "this person" }}?") },
            text = { Text("They will lose access to government jobs and candidate details straight away. Their past actions stay in the audit log.") },
            confirmButton = {
                Button(onClick = {
                    revoking = null
                    scope.launch { runCatching { GovRepo.revokeStaff(s.uid) }.onSuccess { message = "Access removed" }.onFailure { message = it.message } }
                }, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { revoking = null }) { Text("Cancel") } }
        )
    }
}
