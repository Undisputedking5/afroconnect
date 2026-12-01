package com.example.africonnect.model

import com.google.firebase.database.DataSnapshot

/** Government staff roles. Granted only by an admin (staff/{uid} in the database). */
object StaffRoles {
    const val EMPLOYER = "EMPLOYER"
    const val OFFICER = "OFFICER"
    const val ADMIN = "ADMIN"
    val all = listOf(EMPLOYER, OFFICER, ADMIN)

    fun label(role: String) = when (role) {
        EMPLOYER -> "Employer (HR officer)"
        OFFICER -> "Registration officer"
        ADMIN -> "Administrator"
        else -> "Pending approval"
    }
}

object GovJobStatus {
    const val OPEN = "open"
    const val SHORTLISTED = "shortlisted"
    const val INTERVIEWING = "interviewing"
    const val FILLED = "filled"
    const val CLOSED = "closed"

    fun label(s: String) = when (s) {
        OPEN -> "Open"
        SHORTLISTED -> "Shortlisted"
        INTERVIEWING -> "Interviews"
        FILLED -> "Filled"
        CLOSED -> "Closed"
        else -> s.replaceFirstChar { it.uppercase() }
    }
}

/** Candidate outcomes after the shortlist, in the order an employer moves through them. */
object Outcomes {
    val all = listOf("confirmed", "attended", "hired", "reserve", "not_selected", "no_show", "withdrew")
    fun label(s: String) = when (s) {
        "shortlisted" -> "Shortlisted"
        "invited" -> "Invited"
        "confirmed" -> "Confirmed attendance"
        "attended" -> "Attended"
        "hired" -> "Hired"
        "reserve" -> "Reserve list"
        "not_selected" -> "Not selected"
        "no_show" -> "Didn't attend"
        "withdrew" -> "Withdrew"
        else -> s
    }
}

val EducationLevels = listOf(
    "None", "Primary (KCPE)", "Secondary (KCSE)", "Certificate", "Diploma", "Degree", "Postgraduate"
)

val Genders = listOf("Female", "Male", "Other", "Prefer not to say")

val Counties = listOf(
    "Baringo", "Bomet", "Bungoma", "Busia", "Elgeyo-Marakwet", "Embu", "Garissa", "Homa Bay", "Isiolo",
    "Kajiado", "Kakamega", "Kericho", "Kiambu", "Kilifi", "Kirinyaga", "Kisii", "Kisumu", "Kitui", "Kwale",
    "Laikipia", "Lamu", "Machakos", "Makueni", "Mandera", "Marsabit", "Meru", "Migori", "Mombasa",
    "Murang'a", "Nairobi", "Nakuru", "Nandi", "Narok", "Nyamira", "Nyandarua", "Nyeri", "Samburu", "Siaya",
    "Taita-Taveta", "Tana River", "Tharaka-Nithi", "Trans Nzoia", "Turkana", "Uasin Gishu", "Vihiga",
    "Wajir", "West Pokot",
)

data class StaffRecord(
    val uid: String = "",
    val role: String = "",
    val name: String = "",
    val email: String = "",
    val department: String = "",
    val county: String = "",
) {
    val isEmployer get() = role == StaffRoles.EMPLOYER
    val isOfficer get() = role == StaffRoles.OFFICER
    val isAdmin get() = role == StaffRoles.ADMIN

    companion object {
        fun from(s: DataSnapshot) = StaffRecord(
            uid = s.key ?: "", role = s.str("role"), name = s.str("name"), email = s.str("email"),
            department = s.str("department"), county = s.str("county"),
        )
    }
}

data class StaffRequest(
    val uid: String = "",
    val name: String = "",
    val email: String = "",
    val phone: String = "",
    val department: String = "",
    val county: String = "",
    val requestedRole: String = "",
    val requestedAt: Long = 0L,
) {
    companion object {
        fun from(s: DataSnapshot) = StaffRequest(
            uid = s.key ?: "", name = s.str("name"), email = s.str("email"), phone = s.str("phone"),
            department = s.str("department"), county = s.str("county"),
            requestedRole = s.str("requestedRole"), requestedAt = s.long("requestedAt"),
        )
    }
}

data class Weights(
    val skills: Int = 35,
    val experience: Int = 30,
    val education: Int = 15,
    val salary: Int = 10,
    val distance: Int = 10,
) {
    val total get() = skills + experience + education + salary + distance
    fun share(v: Int) = if (total == 0) 20 else Math.round(v * 100f / total)
    fun toMap() = mapOf(
        "skills" to skills, "experience" to experience, "education" to education,
        "salary" to salary, "distance" to distance,
    )

    companion object {
        fun from(s: DataSnapshot) = if (!s.exists()) Weights() else Weights(
            s.int("skills"), s.int("experience"), s.int("education"), s.int("salary"), s.int("distance"),
        )
    }
}

data class Interview(
    val date: String = "",
    val time: String = "",
    val venue: String = "",
    val requirements: List<String> = emptyList(),
    val notes: String = "",
    val contactPhone: String = "",
) {
    companion object {
        fun from(s: DataSnapshot): Interview? = if (!s.exists()) null else Interview(
            s.str("date"), s.str("time"), s.str("venue"), s.strList("requirements"), s.str("notes"), s.str("contactPhone"),
        )
    }
}

data class GovJob(
    val id: String = "",
    val title: String = "",
    val department: String = "",
    val description: String = "",
    val positions: Int = 1,
    val county: String = "",
    val location: String = "",
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val workType: String = "On-site",
    val salaryMin: Double = 0.0,
    val salaryMax: Double = 0.0,
    val skills: List<String> = emptyList(),
    val requiredCertificates: List<String> = emptyList(),
    val minAge: Int = 18,
    val maxAge: Int = 35,
    val minExperience: Double = 0.0,
    val preferredExperience: Double = 3.0,
    val minEducation: Int = 0,
    val maxDistanceKm: Int = 50,
    val weights: Weights = Weights(),
    val postedBy: String = "",
    val postedByName: String = "",
    val postedAt: Long = 0L,
    val status: String = GovJobStatus.OPEN,
    val rankedAt: Long = 0L,
    val rankedTotal: Int = 0,
    val rankedEligible: Int = 0,
    val shortlistedCount: Int = 0,
    val hiredCount: Int = 0,
    val interview: Interview? = null,
) {
    val hasLocation get() = latitude != 0.0 || longitude != 0.0
    val isOpen get() = status == GovJobStatus.OPEN
    val salaryText: String
        get() = when {
            salaryMin > 0 && salaryMax > 0 -> "KES ${fmt(salaryMin)} – ${fmt(salaryMax)} / month"
            salaryMax > 0 -> "Up to KES ${fmt(salaryMax)} / month"
            salaryMin > 0 -> "From KES ${fmt(salaryMin)} / month"
            else -> "Salary not stated"
        }

    companion object {
        private fun fmt(v: Double) = String.format(java.util.Locale.US, "%,.0f", v)

        fun from(s: DataSnapshot) = GovJob(
            id = s.key ?: "",
            title = s.str("title"),
            department = s.str("department"),
            description = s.str("description"),
            positions = s.int("positions").coerceAtLeast(1),
            county = s.str("county"),
            location = s.str("location"),
            latitude = s.dbl("latitude"),
            longitude = s.dbl("longitude"),
            workType = s.str("workType").ifBlank { "On-site" },
            salaryMin = s.dbl("salaryMin"),
            salaryMax = s.dbl("salaryMax"),
            skills = s.strList("skills"),
            requiredCertificates = s.strList("requiredCertificates"),
            minAge = s.int("minAge"),
            maxAge = s.int("maxAge"),
            minExperience = s.dbl("minExperience"),
            preferredExperience = s.dbl("preferredExperience"),
            minEducation = s.int("minEducation"),
            maxDistanceKm = s.int("maxDistanceKm"),
            weights = Weights.from(s.child("weights")),
            postedBy = s.str("postedBy"),
            postedByName = s.str("postedByName"),
            postedAt = s.long("postedAt"),
            status = s.str("status").ifBlank { GovJobStatus.OPEN },
            rankedAt = s.child("ranking").long("rankedAt"),
            rankedTotal = s.child("ranking").int("total"),
            rankedEligible = s.child("ranking").int("eligible"),
            shortlistedCount = s.int("shortlistedCount"),
            hiredCount = s.int("hiredCount"),
            interview = Interview.from(s.child("interview")),
        )
    }
}

data class ScorePart(val key: String, val label: String, val points: Double, val max: Double, val detail: String)

/** One anonymous row of the ranking: no name, gender, ID or phone until the shortlist is confirmed. */
data class RankedCandidate(
    val cvId: String,
    val rank: Int,
    val score: Double,
    val parts: List<ScorePart>,
    val matchedSkills: List<String>,
    val ageBand: String,
    val education: String,
    val experienceYears: Double,
    val county: String,
    val ward: String,
    val certificates: List<String>,
) {
    companion object {
        fun from(s: DataSnapshot): RankedCandidate {
            val sum = s.child("summary")
            return RankedCandidate(
                cvId = s.str("cvId"),
                rank = s.int("rank"),
                score = s.dbl("score"),
                parts = s.child("parts").children.map {
                    ScorePart(it.str("key"), it.str("label"), it.dbl("points"), it.dbl("max"), it.str("detail"))
                },
                matchedSkills = s.strList("matchedSkills"),
                ageBand = sum.str("ageBand"),
                education = sum.str("education"),
                experienceYears = sum.dbl("experienceYears"),
                county = sum.str("county"),
                ward = sum.str("ward"),
                certificates = sum.strList("certificates"),
            )
        }
    }
}

data class Ranking(
    val rankedAt: Long = 0L,
    val total: Int = 0,
    val eligible: Int = 0,
    val failedCounts: Map<String, Int> = emptyMap(),
    val candidates: List<RankedCandidate> = emptyList(),
) {
    companion object {
        fun from(s: DataSnapshot) = Ranking(
            rankedAt = s.long("rankedAt"),
            total = s.int("total"),
            eligible = s.int("eligible"),
            failedCounts = s.child("failedCounts").children.associate { (it.key ?: "") to ((it.value as? Number)?.toInt() ?: 0) },
            candidates = s.child("candidates").children.map { RankedCandidate.from(it) }.sortedBy { it.rank },
        )
    }
}

data class ShortlistEntry(
    val cvId: String = "",
    val name: String = "",
    val phone: String = "",
    val email: String = "",
    val gender: String = "",
    val county: String = "",
    val ward: String = "",
    val ageBand: String = "",
    val education: String = "",
    val experienceYears: Double = 0.0,
    val skills: List<String> = emptyList(),
    val certificates: List<String> = emptyList(),
    val rank: Int = 0,
    val score: Double = 0.0,
    val status: String = "shortlisted",
    val note: String = "",
) {
    companion object {
        fun from(s: DataSnapshot) = ShortlistEntry(
            cvId = s.key ?: "", name = s.str("name"), phone = s.str("phone"), email = s.str("email"),
            gender = s.str("gender"), county = s.str("county"), ward = s.str("ward"), ageBand = s.str("ageBand"),
            education = s.str("education"), experienceYears = s.dbl("experienceYears"),
            skills = s.strList("skills"), certificates = s.strList("certificates"),
            rank = s.int("rank"), score = s.dbl("score"), status = s.str("status"), note = s.str("note"),
        )
    }
}

data class AuditEntry(
    val id: String = "",
    val action: String = "",
    val byName: String = "",
    val at: Long = 0L,
    val details: String = "",
) {
    val label: String
        get() = when (action) {
            "ranked" -> "Ran the matching"
            "shortlist_confirmed" -> "Confirmed the shortlist"
            "interview_scheduled" -> "Scheduled the interview"
            "outcome" -> "Recorded an outcome"
            else -> action
        }

    companion object {
        fun from(s: DataSnapshot): AuditEntry {
            val d = s.child("details")
            val details = when (s.str("action")) {
                "ranked" -> "${d.int("eligible")} of ${d.int("total")} met the must-haves"
                "shortlist_confirmed" -> buildString {
                    append("${d.int("count")} shortlisted")
                    val skipped = d.child("skipped").children.toList()
                    if (skipped.isNotEmpty()) {
                        append(". Skipped: ")
                        append(skipped.joinToString("; ") { "#${it.key?.removePrefix("rank_")} — ${it.value}" })
                    }
                }
                "interview_scheduled" -> "${d.str("date")} ${d.str("time")}, ${d.str("venue")} (${d.int("invited")} invited)"
                "outcome" -> "Rank #${d.int("rank")}: ${Outcomes.label(d.str("from"))} → ${Outcomes.label(d.str("to"))}" +
                    d.str("note").let { if (it.isBlank()) "" else " — $it" }
                else -> ""
            }
            return AuditEntry(s.key ?: "", s.str("action"), s.str("byName"), s.long("at"), details)
        }
    }
}

data class OfficerRegistration(
    val cvId: String = "",
    val name: String = "",
    val county: String = "",
    val ward: String = "",
    val phone: String = "",
    val createdAt: Long = 0L,
) {
    companion object {
        fun from(s: DataSnapshot) = OfficerRegistration(
            s.key ?: "", s.str("name"), s.str("county"), s.str("ward"), s.str("phone"), s.long("createdAt"),
        )
    }
}

data class MapCell(val lat: Double, val lng: Double, val count: Int, val label: String)

data class TalentMapData(
    val total: Int = 0,
    val noLocation: Int = 0,
    val hidden: Int = 0,
    val byCounty: Map<String, Int> = emptyMap(),
    val cells: List<MapCell> = emptyList(),
)

/** Counts keyed by label, sorted largest first. */
typealias Breakdown = List<Pair<String, Int>>

data class GovReport(
    val county: String = "",
    val youthTotal: Int = 0,
    val youthByCounty: Breakdown = emptyList(),
    val youthByGender: Breakdown = emptyList(),
    val youthByAgeBand: Breakdown = emptyList(),
    val youthByEducation: Breakdown = emptyList(),
    val youthBySource: Breakdown = emptyList(),
    val jobsTotal: Int = 0,
    val positions: Int = 0,
    val jobsByStatus: Breakdown = emptyList(),
    val shortlisted: Int = 0,
    val hiredTotal: Int = 0,
    val hiredByGender: Breakdown = emptyList(),
    val hiredByCounty: Breakdown = emptyList(),
    val hiredByAgeBand: Breakdown = emptyList(),
)
