/**
 * AfroConnect Usawa — government youth recruitment backend.
 *
 * Everything that must be fair or private runs here, not in the app:
 * CVs are written and read only by these functions, ranking is computed here,
 * and every decision an employer makes is written to an audit log.
 *
 * Database layout (see database.rules.json for who can read what):
 *   staff/{uid}                     role (EMPLOYER | OFFICER | ADMIN), department, county
 *   staffRequests/{uid}             pending "government staff" sign-ups, approved by an admin
 *   cvs/{cvId}                      youth CVs (functions only, never readable from the app)
 *   cvIndex/{idHash}                national ID → cvId, to stop duplicate registrations
 *   officerRegistrations/{uid}/{cvId}  what an officer registered (name, ward)
 *   govJobs/{jobId}                 job posts with must-haves and weights
 *   matches/{jobId}                 latest ranking, anonymised
 *   shortlists/{jobId}/{cvId}       confirmed shortlist with contact details and outcome
 *   audit/{jobId}/{id}              every action on a job
 *   smsOutbox/{id}                  every SMS sent or attempted
 */
import { initializeApp } from "firebase-admin/app";
import { getDatabase, ServerValue } from "firebase-admin/database";
import { setGlobalOptions } from "firebase-functions/v2";
import { onCall, onRequest, HttpsError, CallableRequest } from "firebase-functions/v2/https";
import { createHash } from "crypto";
import { Cv, JobCriteria, Weights, evaluate, rank, skipsNeedingReason, ageOn, ageBand, EDUCATION_LEVELS, hasSkill } from "./scoring";
import { CleanCv, CvError, idHash, validateCv } from "./cv";
import { sendSms } from "./sms";

// In production Firebase supplies the database URL. The local emulator can't look it up
// without a login and would pick a different instance from the one the rules protect,
// so point it at the project's default instance explicitly.
const emulatorDb = process.env.FUNCTIONS_EMULATOR === "true" ? process.env.FIREBASE_DATABASE_EMULATOR_HOST : undefined;
initializeApp(emulatorDb
  ? { databaseURL: `http://${emulatorDb}?ns=${process.env.GCLOUD_PROJECT}-default-rtdb` }
  : undefined);
setGlobalOptions({ maxInstances: 10 });

const db = () => getDatabase();
const now = () => new Date();
const TS = ServerValue.TIMESTAMP;

type Role = "EMPLOYER" | "OFFICER" | "ADMIN";
interface Staff { uid: string; role: Role; name: string; department: string; county: string }

// ── Helpers ──────────────────────────────────────────────────────────────────

async function requireStaff(req: CallableRequest, roles: Role[]): Promise<Staff> {
  const uid = req.auth?.uid;
  if (!uid) throw new HttpsError("unauthenticated", "Please sign in again.");
  const s = (await db().ref(`staff/${uid}`).get()).val();
  if (!s || !roles.includes(s.role)) {
    throw new HttpsError("permission-denied", "Your account doesn't have permission for this.");
  }
  return { uid, role: s.role, name: s.name || "", department: s.department || "", county: s.county || "" };
}

async function loadJob(jobId: string): Promise<Record<string, any>> {
  if (!jobId || typeof jobId !== "string") throw new HttpsError("invalid-argument", "Missing job.");
  const j = (await db().ref(`govJobs/${jobId}`).get()).val();
  if (!j) throw new HttpsError("not-found", "This job no longer exists.");
  return j;
}

function requireOwner(job: Record<string, any>, staff: Staff) {
  if (staff.role !== "ADMIN" && job.postedBy !== staff.uid) {
    throw new HttpsError("permission-denied", "Only the officer who posted this job can do this.");
  }
}

async function audit(jobId: string, staff: Staff, action: string, details: Record<string, unknown> = {}) {
  await db().ref(`audit/${jobId}`).push({ action, by: staff.uid, byName: staff.name, role: staff.role, at: TS, details });
}

const n = (v: unknown) => (typeof v === "number" && Number.isFinite(v) ? v : parseFloat(String(v ?? "")) || 0);
const strList = (v: unknown): string[] =>
  Array.isArray(v) ? v.map(String).filter(Boolean) : v && typeof v === "object" ? Object.values(v).map(String) : [];

function toCv(id: string, v: Record<string, any>): Cv {
  return {
    id, name: v.name || "", gender: v.gender || "", dob: v.dob || "", county: v.county || "", ward: v.ward || "",
    education: n(v.education), experienceYears: n(v.experienceYears), skills: strList(v.skills),
    certificates: strList(v.certificates), salaryExpectation: n(v.salaryExpectation), lat: n(v.lat), lng: n(v.lng),
    consent: v.consent === true, active: v.active !== false, shortlistCount: n(v.shortlistCount),
  };
}

function toCriteria(j: Record<string, any>): JobCriteria {
  const w = j.weights || {};
  const weights: Weights = {
    skills: n(w.skills), experience: n(w.experience), education: n(w.education), salary: n(w.salary), distance: n(w.distance),
  };
  return {
    skills: strList(j.skills), requiredCertificates: strList(j.requiredCertificates),
    minAge: n(j.minAge), maxAge: n(j.maxAge), minExperience: n(j.minExperience),
    preferredExperience: n(j.preferredExperience), minEducation: n(j.minEducation),
    salaryMin: n(j.salaryMin), salaryMax: n(j.salaryMax), lat: n(j.latitude), lng: n(j.longitude),
    county: j.county || "", maxDistanceKm: n(j.maxDistanceKm), weights,
  };
}

async function allCvs(): Promise<Cv[]> {
  const snap = (await db().ref("cvs").get()).val() || {};
  return Object.entries(snap).map(([id, v]) => toCv(id, v as Record<string, any>));
}

const firstName = (name: string) => name.trim().split(/\s+/)[0] || "there";

// ── CV registration ──────────────────────────────────────────────────────────

async function saveCv(cv: CleanCv, source: "web" | "officer", officer?: Staff): Promise<string> {
  const hash = idHash(cv.idNumber);
  const cvRef = db().ref("cvs").push();
  const cvId = cvRef.key!;
  const claim = await db().ref(`cvIndex/${hash}`).transaction((cur) => (cur ? undefined : cvId));
  if (!claim.committed) {
    throw new CvError("This ID number is already registered. To change your details, visit your ward youth officer.");
  }
  await cvRef.set({
    ...cv, idHash: hash, source, registeredBy: officer?.uid || "", registeredByName: officer?.name || "",
    active: true, shortlistCount: 0, createdAt: TS,
  });
  if (officer) {
    await db().ref(`officerRegistrations/${officer.uid}/${cvId}`).set({
      name: cv.name, county: cv.county, ward: cv.ward, phone: cv.phone, createdAt: TS,
    });
  }
  await sendSms([cv.phone],
    `Hello ${firstName(cv.name)}, your CV is registered with AfroConnect Usawa (ref ${cvId.slice(-6).toUpperCase()}). ` +
    `We will SMS you if you are shortlisted for a government job.`,
    { type: "registered", cvId });
  return cvId;
}

/** Public web form endpoint: POST JSON. No sign-in, so it is rate-limited and de-duplicated by ID number. */
export const submitCv = onRequest({ cors: true }, async (req, res) => {
  if (req.method !== "POST") { res.status(405).json({ ok: false, error: "Use POST" }); return; }
  const body = (typeof req.body === "object" && req.body) || {};
  if (body.website) { res.json({ ok: true, ref: "OK" }); return; } // honeypot field: bots fill it, people don't

  const ip = String(req.headers["x-forwarded-for"] || req.ip || "").split(",")[0].trim();
  const bucket = `${createHash("sha256").update(ip).digest("hex").slice(0, 24)}_${Math.floor(Date.now() / 3_600_000)}`;
  const tx = await db().ref(`rateLimits/${bucket}`).transaction((c) => ((c || 0) >= 20 ? undefined : (c || 0) + 1));
  if (!tx.committed) { res.status(429).json({ ok: false, error: "Too many registrations from this connection. Try again later." }); return; }

  try {
    const cvId = await saveCv(validateCv(body), "web");
    res.json({ ok: true, ref: cvId.slice(-6).toUpperCase() });
  } catch (e) {
    if (e instanceof CvError) { res.status(400).json({ ok: false, error: e.message }); return; }
    console.error(e);
    res.status(500).json({ ok: false, error: "Something went wrong. Please try again." });
  }
});

/** Officers (and admins) register youth from the app. */
export const registerYouth = onCall(async (req) => {
  const staff = await requireStaff(req, ["OFFICER", "ADMIN"]);
  try {
    const cvId = await saveCv(validateCv(req.data || {}), "officer", staff);
    return { cvId, ref: cvId.slice(-6).toUpperCase() };
  } catch (e) {
    if (e instanceof CvError) throw new HttpsError("invalid-argument", e.message);
    throw e;
  }
});

// ── Matching and shortlisting ────────────────────────────────────────────────

export const rankCandidates = onCall({ memory: "512MiB", timeoutSeconds: 120 }, async (req) => {
  const staff = await requireStaff(req, ["EMPLOYER", "ADMIN"]);
  const jobId = String(req.data?.jobId || "");
  const job = await loadJob(jobId);
  requireOwner(job, staff);
  if ((job.status || "open") !== "open") {
    throw new HttpsError("failed-precondition", "The shortlist is already confirmed, so the ranking is locked.");
  }
  const result = rank(await allCvs(), toCriteria(job), jobId, now());
  // Database keys can't contain . $ # [ ] /, and failure reasons can include certificate names.
  result.failedCounts = Object.fromEntries(
    Object.entries(result.failedCounts).map(([k, v]) => [k.replace(/[.$#[\]/]/g, " ").slice(0, 120), v])
  );
  await db().ref(`matches/${jobId}`).set({ ...result, rankedAt: TS, rankedBy: staff.uid });
  await db().ref(`govJobs/${jobId}/ranking`).set({ rankedAt: TS, total: result.total, eligible: result.eligible });
  await audit(jobId, staff, "ranked", { total: result.total, eligible: result.eligible, weights: job.weights || {} });
  return { total: result.total, eligible: result.eligible, failedCounts: result.failedCounts };
});

export const confirmShortlist = onCall(async (req) => {
  const staff = await requireStaff(req, ["EMPLOYER", "ADMIN"]);
  const jobId = String(req.data?.jobId || "");
  const selected: string[] = Array.isArray(req.data?.cvIds) ? req.data.cvIds.map(String) : [];
  const reasons: Record<string, string> = (req.data?.skipReasons && typeof req.data.skipReasons === "object") ? req.data.skipReasons : {};
  const job = await loadJob(jobId);
  requireOwner(job, staff);
  if ((job.status || "open") !== "open") throw new HttpsError("failed-precondition", "This shortlist is already confirmed.");
  if (selected.length === 0 || selected.length > 200) throw new HttpsError("invalid-argument", "Choose between 1 and 200 candidates.");

  const match = (await db().ref(`matches/${jobId}`).get()).val();
  const ranked = Object.values(match?.candidates || {}) as { cvId: string; rank: number; score: number }[];
  if (ranked.length === 0) throw new HttpsError("failed-precondition", "Run the matching first.");
  const byId = new Map(ranked.map((c) => [c.cvId, c]));
  const unknown = selected.filter((id) => !byId.has(id));
  if (unknown.length) throw new HttpsError("invalid-argument", "Some candidates are not in the current ranking. Run the matching again.");
  const missing = skipsNeedingReason(ranked, selected, reasons);
  if (missing.length) {
    const ranks = missing.map((id) => `#${byId.get(id)!.rank}`).join(", ");
    throw new HttpsError("failed-precondition", `Give a reason for skipping higher-ranked candidates: ${ranks}`);
  }

  const updates: Record<string, unknown> = {};
  const phones: string[] = [];
  for (const cvId of selected) {
    const cv = (await db().ref(`cvs/${cvId}`).get()).val();
    if (!cv) continue;
    const c = byId.get(cvId)!;
    updates[`shortlists/${jobId}/${cvId}`] = {
      name: cv.name, phone: cv.phone, email: cv.email || "", gender: cv.gender || "", county: cv.county, ward: cv.ward || "",
      ageBand: ageBand(ageOn(cv.dob, now())), education: EDUCATION_LEVELS[n(cv.education)] || "",
      experienceYears: n(cv.experienceYears), skills: cv.skills || [], certificates: cv.certificates || [],
      rank: c.rank, score: c.score, status: "shortlisted", updatedAt: TS,
    };
    updates[`cvs/${cvId}/shortlistCount`] = ServerValue.increment(1);
    phones.push(cv.phone);
  }
  updates[`govJobs/${jobId}/status`] = "shortlisted";
  updates[`govJobs/${jobId}/shortlistedCount`] = selected.length;
  updates[`govJobs/${jobId}/shortlistedAt`] = TS;
  await db().ref().update(updates);

  const skipped = Object.fromEntries(
    ranked.filter((c) => c.rank < Math.max(...selected.map((id) => byId.get(id)!.rank)) && !selected.includes(c.cvId))
      .map((c) => [`rank_${c.rank}`, String(reasons[c.cvId] || "").slice(0, 300)])
  );
  await audit(jobId, staff, "shortlist_confirmed", { count: selected.length, ranks: selected.map((id) => byId.get(id)!.rank), skipped });
  await sendSms(phones,
    `Good news! You have been shortlisted for "${job.title}" (${job.department || "Government of Kenya"}). ` +
    `Interview details will follow by SMS.`,
    { type: "shortlisted", jobId });
  return { shortlisted: selected.length };
});

export const scheduleInterview = onCall(async (req) => {
  const staff = await requireStaff(req, ["EMPLOYER", "ADMIN"]);
  const d = req.data || {};
  const jobId = String(d.jobId || "");
  const job = await loadJob(jobId);
  requireOwner(job, staff);
  if (!["shortlisted", "interviewing"].includes(job.status)) throw new HttpsError("failed-precondition", "Confirm the shortlist first.");
  const date = String(d.date || "").trim().slice(0, 40);
  const time = String(d.time || "").trim().slice(0, 20);
  const venue = String(d.venue || "").trim().slice(0, 160);
  const requirements = strList(d.requirements).map((r) => r.trim().slice(0, 80)).filter(Boolean).slice(0, 20);
  const notes = String(d.notes || "").trim().slice(0, 500);
  const contact = String(d.contactPhone || "").trim().slice(0, 20);
  if (!date || !time || !venue) throw new HttpsError("invalid-argument", "Enter the interview date, time and venue.");

  const list = (await db().ref(`shortlists/${jobId}`).get()).val() || {};
  const invite = Object.entries(list).filter(([, v]: [string, any]) => ["shortlisted", "invited", "confirmed"].includes(v.status));
  const updates: Record<string, unknown> = {
    [`govJobs/${jobId}/interview`]: { date, time, venue, requirements, notes, contactPhone: contact, scheduledAt: TS },
    [`govJobs/${jobId}/status`]: "interviewing",
  };
  invite.forEach(([cvId, v]: [string, any]) => { if (v.status === "shortlisted") updates[`shortlists/${jobId}/${cvId}/status`] = "invited"; });
  await db().ref().update(updates);
  await audit(jobId, staff, "interview_scheduled", { date, time, venue, requirements, invited: invite.length });

  const bring = requirements.length ? ` Bring: ${requirements.join(", ")}.` : "";
  const call = contact ? ` Questions: ${contact}.` : "";
  await sendSms(invite.map(([, v]: [string, any]) => v.phone),
    `Interview for "${job.title}": ${date} at ${time}, ${venue}.${bring}${call}`,
    { type: "interview", jobId });
  return { invited: invite.length };
});

const OUTCOMES = ["confirmed", "attended", "hired", "reserve", "not_selected", "no_show", "withdrew"];

export const recordOutcome = onCall(async (req) => {
  const staff = await requireStaff(req, ["EMPLOYER", "ADMIN"]);
  const jobId = String(req.data?.jobId || "");
  const cvId = String(req.data?.cvId || "");
  const outcome = String(req.data?.outcome || "");
  const note = String(req.data?.note || "").trim().slice(0, 300);
  if (!OUTCOMES.includes(outcome)) throw new HttpsError("invalid-argument", "Unknown outcome.");
  const job = await loadJob(jobId);
  requireOwner(job, staff);
  const entry = (await db().ref(`shortlists/${jobId}/${cvId}`).get()).val();
  if (!entry) throw new HttpsError("not-found", "This candidate is not on the shortlist.");
  if (entry.status === outcome) return { status: outcome };

  const updates: Record<string, unknown> = {
    [`shortlists/${jobId}/${cvId}/status`]: outcome,
    [`shortlists/${jobId}/${cvId}/note`]: note,
    [`shortlists/${jobId}/${cvId}/updatedAt`]: TS,
  };
  const wasHired = entry.status === "hired";
  const hiredCount = n(job.hiredCount) + (outcome === "hired" ? 1 : 0) - (wasHired ? 1 : 0);
  updates[`govJobs/${jobId}/hiredCount`] = Math.max(0, hiredCount);
  if (outcome === "hired") {
    updates[`cvs/${cvId}/hiredJobId`] = jobId;
    updates[`cvs/${cvId}/hiredAt`] = TS;
  } else if (wasHired) {
    updates[`cvs/${cvId}/hiredJobId`] = null;
    updates[`cvs/${cvId}/hiredAt`] = null;
  }
  const positions = Math.max(1, n(job.positions) || 1);
  if (hiredCount >= positions) updates[`govJobs/${jobId}/status`] = "filled";
  else if (job.status === "filled") updates[`govJobs/${jobId}/status`] = "interviewing";
  await db().ref().update(updates);
  await audit(jobId, staff, "outcome", { rank: entry.rank, from: entry.status, to: outcome, note });

  if (outcome === "hired") {
    await sendSms([entry.phone],
      `Congratulations ${firstName(entry.name)}! You have been selected for "${job.title}" (${job.department || "Government of Kenya"}). ` +
      `The office will contact you about the next steps.`, { type: "hired", jobId });
  } else if (outcome === "not_selected") {
    await sendSms([entry.phone],
      `Thank you for attending the interview for "${job.title}". You were not selected this time. ` +
      `Your CV stays in the system for future jobs.`, { type: "not_selected", jobId });
  }
  return { status: outcome, hiredCount };
});

// ── Map and reports ──────────────────────────────────────────────────────────

const CELL = 0.05; // degrees, about 5.5 km
const MIN_CELL = 3; // smaller groups are hidden to protect privacy

export const talentMap = onCall({ memory: "512MiB" }, async (req) => {
  await requireStaff(req, ["EMPLOYER", "OFFICER", "ADMIN"]);
  const jobId = String(req.data?.jobId || "");
  const skill = String(req.data?.skill || "").trim();
  let cvs = (await allCvs()).filter((c) => c.consent && c.active);
  if (jobId) {
    const criteria = toCriteria(await loadJob(jobId));
    cvs = cvs.filter((c) => evaluate(c, criteria, now()).eligible);
  }
  if (skill) cvs = cvs.filter((c) => hasSkill(skill, c.skills) || hasSkill(skill, c.certificates));

  const cells = new Map<string, { lat: number; lng: number; count: number; places: Record<string, number> }>();
  let noLocation = 0;
  for (const c of cvs) {
    if (c.lat === 0 && c.lng === 0) { noLocation++; continue; }
    const la = Math.floor(c.lat / CELL), lo = Math.floor(c.lng / CELL);
    const k = `${la}:${lo}`;
    const cell = cells.get(k) || { lat: (la + 0.5) * CELL, lng: (lo + 0.5) * CELL, count: 0, places: {} };
    cell.count++;
    const place = c.ward ? `${c.ward}, ${c.county}` : c.county;
    cell.places[place] = (cell.places[place] || 0) + 1;
    cells.set(k, cell);
  }
  const visible = [...cells.values()].filter((c) => c.count >= MIN_CELL);
  const byCounty: Record<string, number> = {};
  cvs.forEach((c) => (byCounty[c.county] = (byCounty[c.county] || 0) + 1));
  return {
    total: cvs.length,
    noLocation,
    hidden: [...cells.values()].filter((c) => c.count < MIN_CELL).reduce((a, c) => a + c.count, 0),
    byCounty,
    cells: visible.map((c) => ({
      lat: Math.round(c.lat * 1e4) / 1e4, lng: Math.round(c.lng * 1e4) / 1e4, count: c.count,
      label: Object.entries(c.places).sort((a, b) => b[1] - a[1])[0][0],
    })),
  };
});

function bump(m: Record<string, number>, k: string) { m[k || "Unknown"] = (m[k || "Unknown"] || 0) + 1; }

export const govReport = onCall({ memory: "512MiB" }, async (req) => {
  await requireStaff(req, ["EMPLOYER", "OFFICER", "ADMIN"]);
  const county = String(req.data?.county || "");
  const t = now();
  const cvsRaw = (await db().ref("cvs").get()).val() || {};
  const jobsRaw = (await db().ref("govJobs").get()).val() || {};
  const listsRaw = (await db().ref("shortlists").get()).val() || {};

  const youth = { total: 0, byCounty: {}, byGender: {}, byAgeBand: {}, byEducation: {}, bySource: {} } as Record<string, any>;
  const hired = { total: 0, byCounty: {}, byGender: {}, byAgeBand: {} } as Record<string, any>;
  for (const v of Object.values(cvsRaw) as Record<string, any>[]) {
    if (county && v.county !== county) continue;
    youth.total++;
    bump(youth.byCounty, v.county); bump(youth.byGender, v.gender); bump(youth.byAgeBand, ageBand(ageOn(v.dob || "", t)));
    bump(youth.byEducation, EDUCATION_LEVELS[n(v.education)]); bump(youth.bySource, v.source === "officer" ? "Officer" : "Web form");
    if (v.hiredJobId) {
      hired.total++;
      bump(hired.byCounty, v.county); bump(hired.byGender, v.gender); bump(hired.byAgeBand, ageBand(ageOn(v.dob || "", t)));
    }
  }
  const jobs = { total: 0, positions: 0, byStatus: {} } as Record<string, any>;
  let shortlisted = 0;
  for (const [id, j] of Object.entries(jobsRaw) as [string, Record<string, any>][]) {
    if (county && j.county !== county) continue;
    jobs.total++;
    jobs.positions += Math.max(1, n(j.positions) || 1);
    bump(jobs.byStatus, j.status || "open");
    shortlisted += Object.keys(listsRaw[id] || {}).length;
  }
  return { county: county || "All counties", youth, jobs, shortlisted, hired };
});
