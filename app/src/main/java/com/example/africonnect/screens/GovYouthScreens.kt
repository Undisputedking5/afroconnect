package com.example.africonnect.screens

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.africonnect.data.GovRepo
import com.example.africonnect.model.*
import com.example.africonnect.navigation.Nav
import com.example.africonnect.ui.components.*
import com.example.africonnect.util.currentLocation
import com.example.africonnect.util.shareText
import com.example.africonnect.util.splitSkills
import com.example.africonnect.util.timeAgo
import com.example.africonnect.viewmodel.AppViewModel
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

/** Public web form where youth register themselves (Firebase Hosting). */
const val YOUTH_FORM_URL = "https://africonnect-ab9c9.web.app"

@Composable
fun OfficerHomeScreen(staff: StaffRecord, app: AppViewModel, nav: Nav) {
    val context = LocalContext.current
    val regs by remember(staff.uid) { GovRepo.observeMyRegistrations(staff.uid).catch { emit(emptyList()) } }.collectAsState(initial = emptyList())
    val today = regs.count { System.currentTimeMillis() - it.createdAt < 86_400_000L }

    Scaffold(
        topBar = { AppTopBar("Register youth", subtitle = listOf(staff.department, staff.county).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { null }) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = nav::registerYouth, icon = { Icon(Icons.Filled.PersonAdd, null) }, text = { Text("Register a youth") },
                containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary,
            )
        },
        contentWindowInsets = WindowInsets(0),
    ) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatTile("Registered by you", "${regs.size}", Icons.Outlined.Groups, Modifier.weight(1f))
                    StatTile("Today", "$today", Icons.Outlined.Today, Modifier.weight(1f))
                }
            }
            item {
                AppCard(onClick = { shareText(context, "Register your CV for government jobs (free): $YOUTH_FORM_URL") }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Share, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Youth with a phone can register themselves", style = MaterialTheme.typography.titleSmall)
                            Text("Share the link: ${YOUTH_FORM_URL.removePrefix("https://")}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            item { SectionHeader("Your registrations") }
            if (regs.isEmpty()) item {
                EmptyState(Icons.Outlined.HowToReg, "No one registered yet", "Register youth who don't have internet access. Each CV is checked for duplicates by ID number.")
            }
            items(regs, key = { it.cvId }) { r ->
                AppCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Avatar("", r.name, 40.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(r.name, style = MaterialTheme.typography.titleSmall)
                            Text(listOf(r.ward, r.county).filter { it.isNotBlank() }.joinToString(", "), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(timeAgo(r.createdAt), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
fun RegisterYouthScreen(app: AppViewModel, nav: Nav) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val staff by app.staff.collectAsState()
    var form by remember { mutableIntStateOf(0) } // bump to clear the form

    key(form) {
        var name by remember { mutableStateOf("") }
        var idNumber by remember { mutableStateOf("") }
        var dob by remember { mutableStateOf("") }
        var gender by remember { mutableStateOf(Genders.last()) }
        var phone by remember { mutableStateOf("") }
        var email by remember { mutableStateOf("") }
        var county by remember { mutableStateOf(staff?.county.orEmpty()) }
        var ward by remember { mutableStateOf("") }
        var education by remember { mutableIntStateOf(2) }
        var experience by remember { mutableStateOf("") }
        var skills by remember { mutableStateOf("") }
        var certificates by remember { mutableStateOf("") }
        var salary by remember { mutableStateOf("") }
        var lat by remember { mutableDoubleStateOf(0.0) }
        var lng by remember { mutableDoubleStateOf(0.0) }
        var consent by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf<String?>(null) }
        var saving by remember { mutableStateOf(false) }
        var locating by remember { mutableStateOf(false) }
        var doneRef by remember { mutableStateOf<String?>(null) }

        val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
            if (granted.values.any { it }) {
                locating = true
                scope.launch {
                    val p = currentLocation(context)
                    if (p != null) { lat = p.lat; lng = p.lng } else error = "Couldn't get the location. Turn on location services."
                    locating = false
                }
            }
        }

        fun submit() {
            error = when {
                name.trim().split(Regex("\\s+")).size < 2 -> "Enter their full name (first and last name)"
                !Regex("^\\d{6,10}$").matches(idNumber.trim()) -> "Enter a valid national ID number"
                !Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(dob.trim()) -> "Enter the date of birth as YYYY-MM-DD"
                phone.filter(Char::isDigit).length < 9 -> "Enter a valid phone number"
                county.isBlank() -> "Choose their county"
                !consent -> "Read the consent statement to the youth and tick the box"
                else -> null
            }
            if (error != null) return
            saving = true
            scope.launch {
                runCatching {
                    GovRepo.registerYouth(
                        mapOf(
                            "name" to name.trim(), "idNumber" to idNumber.trim(), "dob" to dob.trim(), "gender" to gender,
                            "phone" to phone.trim(), "email" to email.trim(), "county" to county, "ward" to ward.trim(),
                            "education" to education, "experienceYears" to (experience.toDoubleOrNull() ?: 0.0),
                            "skills" to skills.splitSkills(), "certificates" to certificates.splitSkills(),
                            "salaryExpectation" to (salary.toDoubleOrNull() ?: 0.0), "lat" to lat, "lng" to lng, "consent" to true,
                        )
                    )
                }.onSuccess { doneRef = it }.onFailure { error = it.message }
                saving = false
            }
        }

        Scaffold(
            topBar = { AppTopBar("Register a youth", nav::back) },
            bottomBar = {
                Surface(tonalElevation = 3.dp) {
                    PrimaryButton("Register CV", ::submit, Modifier.navigationBarsPadding().padding(16.dp), loading = saving, icon = Icons.Outlined.HowToReg)
                }
            }
        ) { pad ->
            Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(16.dp)) {
                ErrorBanner(error)
                FormSection("Who")
                AppTextField(name, { name = it; error = null }, "Full name", leadingIcon = Icons.Outlined.Person)
                Spacer(Modifier.height(12.dp))
                AppTextField(idNumber, { idNumber = it.filter(Char::isDigit); error = null }, "National ID number", keyboardType = KeyboardType.Number, leadingIcon = Icons.Outlined.Badge)
                Spacer(Modifier.height(12.dp))
                AppTextField(dob, { dob = it.filter { c -> c.isDigit() || c == '-' }.take(10); error = null }, "Date of birth", placeholder = "YYYY-MM-DD",
                    keyboardType = KeyboardType.Number, leadingIcon = Icons.Outlined.Cake)
                Spacer(Modifier.height(12.dp))
                ChoicePicker("Gender", Genders, gender, { gender = it })
                Spacer(Modifier.height(12.dp))
                AppTextField(phone, { phone = it; error = null }, "Phone (for SMS)", placeholder = "0712 345 678", keyboardType = KeyboardType.Phone, leadingIcon = Icons.Outlined.Phone)
                Spacer(Modifier.height(12.dp))
                AppTextField(email, { email = it }, "Email (optional)", keyboardType = KeyboardType.Email, leadingIcon = Icons.Outlined.Email)

                FormSection("Where they live")
                CountyPicker(county, { county = it; error = null })
                Spacer(Modifier.height(12.dp))
                AppTextField(ward, { ward = it }, "Ward", placeholder = "e.g. Kondele")
                TextButton(onClick = { permission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) }, enabled = !locating) {
                    if (locating) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp) else Icon(Icons.Outlined.MyLocation, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (lat != 0.0) "Location pinned" else "Pin this location (only if you're in their home area)")
                }

                FormSection("Education and experience")
                ChoicePicker("Highest education", EducationLevels, EducationLevels[education], { education = EducationLevels.indexOf(it).coerceAtLeast(0) })
                Spacer(Modifier.height(12.dp))
                AppTextField(experience, { experience = it.filter { c -> c.isDigit() || c == '.' } }, "Years of work experience", keyboardType = KeyboardType.Decimal)
                Spacer(Modifier.height(12.dp))
                AppTextField(skills, { skills = it }, "Skills", placeholder = "Driving, Carpentry, Computer packages", supporting = "Separate with commas")
                if (skills.splitSkills().isNotEmpty()) SkillChips(skills.splitSkills())
                Spacer(Modifier.height(12.dp))
                AppTextField(certificates, { certificates = it }, "Licences and certificates", placeholder = "Driving licence BCE, Certificate in ICT", supporting = "Separate with commas")
                Spacer(Modifier.height(12.dp))
                AppTextField(salary, { salary = it.filter(Char::isDigit) }, "Expected monthly salary (KES, optional)", keyboardType = KeyboardType.Number)

                FormSection("Consent")
                Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable { consent = !consent }.padding(vertical = 6.dp), verticalAlignment = Alignment.Top) {
                    Checkbox(consent, { consent = it })
                    Text(
                        "I read this to the youth and they agree: their CV will be used to match them to government jobs automatically. " +
                            "Employers see their name and phone number only if they are shortlisted. They will get SMS updates and can ask a youth officer to remove their CV at any time.",
                        style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 12.dp)
                    )
                }
                Spacer(Modifier.height(24.dp))
            }
        }

        doneRef?.let { ref ->
            AlertDialog(
                onDismissRequest = {},
                icon = { Icon(Icons.Outlined.CheckCircle, null) },
                title = { Text("CV registered") },
                text = { Text("${name.trim()} is registered (ref $ref) and will get an SMS confirmation. They'll be considered for every matching government job.") },
                confirmButton = { Button(onClick = { form++ }) { Text("Register another") } },
                dismissButton = { TextButton(onClick = nav::back) { Text("Done") } },
            )
        }
    }
}
