package com.example.africonnect.data

import com.example.africonnect.model.*
import com.google.firebase.database.ServerValue
import com.google.firebase.functions.FirebaseFunctions
import com.google.firebase.functions.FirebaseFunctionsException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

/**
 * Government recruitment (Usawa). Reads go straight to the database (the rules
 * decide who sees what); anything that must be fair or private — CVs, ranking,
 * shortlisting, interviews, outcomes, reports — goes through Cloud Functions.
 */
object GovRepo {
    /** Set once at startup (an emulator-bound instance in CI test builds). */
    var functions: FirebaseFunctions? = null
    private val fn: FirebaseFunctions get() = functions ?: FirebaseFunctions.getInstance()
    private val db get() = Repo.db
    private val uid get() = Repo.uid

    private suspend fun call(name: String, data: Map<String, Any?> = emptyMap()): Any? = try {
        fn.getHttpsCallable(name).call(data).await().getData()
    } catch (e: FirebaseFunctionsException) {
        throw IllegalStateException(
            when (e.code) {
                FirebaseFunctionsException.Code.NOT_FOUND ->
                    if (e.message.isNullOrBlank() || e.message == "NOT_FOUND")
                        "The server isn't set up yet. Ask your administrator to deploy the Cloud Functions."
                    else e.message!!
                FirebaseFunctionsException.Code.UNAVAILABLE -> "Couldn't reach the server. Check your connection."
                else -> e.message ?: "Something went wrong"
            }, e
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun Any?.asMap(): Map<String, Any?> = (this as? Map<String, Any?>) ?: emptyMap()
    private fun Any?.asInt(): Int = (this as? Number)?.toInt() ?: 0
    private fun Any?.asDouble(): Double = (this as? Number)?.toDouble() ?: 0.0
    private fun Any?.breakdown(): Breakdown =
        asMap().map { (k, v) -> k to v.asInt() }.sortedByDescending { it.second }

    // ── Staff ────────────────────────────────────────────────────────────────
    fun observeMyStaff(uid: String): Flow<StaffRecord?> =
        if (uid.isBlank()) flowOf(null)
        else db.child("staff").child(uid).observe().map { if (it.exists()) StaffRecord.from(it) else null }

    fun observeMyStaffRequest(uid: String): Flow<StaffRequest?> =
        if (uid.isBlank()) flowOf(null)
        else db.child("staffRequests").child(uid).observe().map { if (it.exists()) StaffRequest.from(it) else null }

    suspend fun requestStaffAccess(me: UserProfile, department: String, county: String, phone: String, role: String) {
        db.child("staffRequests").child(me.uid).setValue(
            mapOf(
                "name" to me.displayName, "email" to me.email, "phone" to phone.trim(),
                "department" to department.trim(), "county" to county, "requestedRole" to role,
                "requestedAt" to ServerValue.TIMESTAMP,
            )
        ).await()
    }

    fun observeStaffRequests(): Flow<List<StaffRequest>> =
        db.child("staffRequests").observe().map { s -> s.children.map { StaffRequest.from(it) }.sortedBy { it.requestedAt } }

    fun observeAllStaff(): Flow<List<StaffRecord>> =
        db.child("staff").observe().map { s -> s.children.map { StaffRecord.from(it) }.sortedBy { it.name.lowercase() } }

    suspend fun approveStaff(req: StaffRequest, role: String, department: String, county: String) {
        db.updateChildren(
            mapOf(
                "staff/${req.uid}" to mapOf(
                    "role" to role, "name" to req.name, "email" to req.email, "phone" to req.phone,
                    "department" to department.trim(), "county" to county,
                    "approvedBy" to uid, "approvedAt" to ServerValue.TIMESTAMP,
                ),
                "staffRequests/${req.uid}" to null,
            )
        ).await()
    }

    suspend fun rejectStaffRequest(uid: String) { db.child("staffRequests").child(uid).removeValue().await() }

    suspend fun revokeStaff(uid: String) { db.child("staff").child(uid).removeValue().await() }

    // ── Jobs ─────────────────────────────────────────────────────────────────
    fun observeGovJobs(): Flow<List<GovJob>> =
        db.child("govJobs").observe().map { s -> s.children.map { GovJob.from(it) }.sortedByDescending { it.postedAt } }

    fun observeGovJob(jobId: String): Flow<GovJob?> =
        db.child("govJobs").child(jobId).observe().map { if (it.exists()) GovJob.from(it) else null }

    suspend fun postGovJob(fields: Map<String, Any?>): String {
        val ref = db.child("govJobs").push()
        ref.setValue(
            fields + mapOf("postedBy" to uid, "status" to GovJobStatus.OPEN, "postedAt" to ServerValue.TIMESTAMP)
        ).await()
        return ref.key!!
    }

    suspend fun updateGovJob(jobId: String, fields: Map<String, Any?>) {
        db.child("govJobs").child(jobId).updateChildren(fields).await()
    }

    suspend fun closeGovJob(jobId: String) {
        db.child("govJobs").child(jobId).child("status").setValue(GovJobStatus.CLOSED).await()
    }

    suspend fun deleteGovJob(jobId: String) { db.child("govJobs").child(jobId).removeValue().await() }

    fun observeRanking(jobId: String): Flow<Ranking?> =
        db.child("matches").child(jobId).observe().map { if (it.exists()) Ranking.from(it) else null }

    fun observeShortlist(jobId: String): Flow<List<ShortlistEntry>> =
        db.child("shortlists").child(jobId).observe().map { s -> s.children.map { ShortlistEntry.from(it) }.sortedBy { it.rank } }

    fun observeAudit(jobId: String): Flow<List<AuditEntry>> =
        db.child("audit").child(jobId).observe().map { s -> s.children.map { AuditEntry.from(it) }.sortedByDescending { it.at } }

    suspend fun rankCandidates(jobId: String): Pair<Int, Int> {
        val r = call("rankCandidates", mapOf("jobId" to jobId)).asMap()
        return r["eligible"].asInt() to r["total"].asInt()
    }

    suspend fun confirmShortlist(jobId: String, cvIds: List<String>, skipReasons: Map<String, String>) {
        call("confirmShortlist", mapOf("jobId" to jobId, "cvIds" to cvIds, "skipReasons" to skipReasons))
    }

    suspend fun scheduleInterview(jobId: String, interview: Interview): Int {
        val r = call(
            "scheduleInterview", mapOf(
                "jobId" to jobId, "date" to interview.date, "time" to interview.time, "venue" to interview.venue,
                "requirements" to interview.requirements, "notes" to interview.notes, "contactPhone" to interview.contactPhone,
            )
        ).asMap()
        return r["invited"].asInt()
    }

    suspend fun recordOutcome(jobId: String, cvId: String, outcome: String, note: String = "") {
        call("recordOutcome", mapOf("jobId" to jobId, "cvId" to cvId, "outcome" to outcome, "note" to note))
    }

    // ── Youth registration (officers) ────────────────────────────────────────
    suspend fun registerYouth(cv: Map<String, Any?>): String =
        call("registerYouth", cv).asMap()["ref"]?.toString() ?: ""

    fun observeMyRegistrations(uid: String): Flow<List<OfficerRegistration>> =
        if (uid.isBlank()) flowOf(emptyList())
        else db.child("officerRegistrations").child(uid).observe()
            .map { s -> s.children.map { OfficerRegistration.from(it) }.sortedByDescending { it.createdAt } }

    // ── Map and reports ──────────────────────────────────────────────────────
    suspend fun talentMap(jobId: String = "", skill: String = ""): TalentMapData {
        val r = call("talentMap", mapOf("jobId" to jobId, "skill" to skill)).asMap()
        @Suppress("UNCHECKED_CAST")
        val cells = (r["cells"] as? List<Any?>).orEmpty().map { it.asMap() }.map {
            MapCell(it["lat"].asDouble(), it["lng"].asDouble(), it["count"].asInt(), it["label"]?.toString().orEmpty())
        }
        return TalentMapData(
            total = r["total"].asInt(), noLocation = r["noLocation"].asInt(), hidden = r["hidden"].asInt(),
            byCounty = r["byCounty"].asMap().mapValues { it.value.asInt() }, cells = cells,
        )
    }

    suspend fun report(county: String = ""): GovReport {
        val r = call("govReport", mapOf("county" to county)).asMap()
        val y = r["youth"].asMap()
        val j = r["jobs"].asMap()
        val h = r["hired"].asMap()
        return GovReport(
            county = r["county"]?.toString().orEmpty(),
            youthTotal = y["total"].asInt(),
            youthByCounty = y["byCounty"].breakdown(),
            youthByGender = y["byGender"].breakdown(),
            youthByAgeBand = y["byAgeBand"].breakdown().sortedBy { it.first },
            youthByEducation = y["byEducation"].breakdown(),
            youthBySource = y["bySource"].breakdown(),
            jobsTotal = j["total"].asInt(),
            positions = j["positions"].asInt(),
            jobsByStatus = j["byStatus"].breakdown(),
            shortlisted = r["shortlisted"].asInt(),
            hiredTotal = h["total"].asInt(),
            hiredByGender = h["byGender"].breakdown(),
            hiredByCounty = h["byCounty"].breakdown(),
            hiredByAgeBand = h["byAgeBand"].breakdown().sortedBy { it.first },
        )
    }
}
