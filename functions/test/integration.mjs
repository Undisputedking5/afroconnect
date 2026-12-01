// End-to-end test of the Usawa backend against the Firebase emulators
// (Auth, Realtime Database with this repo's rules, Functions).
// Run with: firebase emulators:exec --only auth,database,functions "node functions/test/integration.mjs"
import assert from "node:assert/strict";

const PROJECT = process.env.GCLOUD_PROJECT || "africonnect-ab9c9";
let NS = `${PROJECT}-default-rtdb`; // replaced below by the instance the functions actually use
const AUTH = "http://127.0.0.1:9099";
const DB = "http://127.0.0.1:9000";
const FN = `http://127.0.0.1:5001/${PROJECT}/us-central1`;

let step = 0;
const log = (m) => console.log(`${String(++step).padStart(2, "0")}. ${m}`);

async function signUp(email) {
  const r = await fetch(`${AUTH}/identitytoolkit.googleapis.com/v1/accounts:signUp?key=fake`, {
    method: "POST", headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ email, password: "secret123", returnSecureToken: true }),
  }).then((r) => r.json());
  return { uid: r.localId, token: r.idToken };
}

/** Database REST call. token "owner" bypasses rules (admin); otherwise rules apply. */
async function db(method, path, token, body) {
  const auth = token === "owner" ? "" : `&auth=${token}`;
  const r = await fetch(`${DB}/${path}.json?ns=${NS}${auth}`, {
    method, headers: token === "owner" ? { Authorization: "Bearer owner" } : {},
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  return { status: r.status, body: await r.json().catch(() => null) };
}

async function call(name, token, data) {
  const r = await fetch(`${FN}/${name}`, {
    method: "POST",
    headers: { "Content-Type": "application/json", ...(token ? { Authorization: `Bearer ${token}` } : {}) },
    body: JSON.stringify({ data }),
  });
  const j = await r.json();
  if (j.error) { const e = new Error(j.error.message); e.status = j.error.status; throw e; }
  return j.result;
}

async function submitCv(cv) {
  const r = await fetch(`${FN}/submitCv`, { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(cv) });
  return { status: r.status, body: await r.json() };
}

const base = {
  gender: "Female", county: "Nairobi", ward: "Kilimani", education: 2, skills: ["Driving", "First aid"],
  certificates: ["Driving licence BCE"], salaryExpectation: 25000, consent: true, lat: -1.29, lng: 36.78,
};

// ── CV registration ──────────────────────────────────────────────────────────
const people = [
  { name: "Achieng Otieno", idNumber: "20000001", dob: "2000-01-10", phone: "0711000001", experienceYears: 6 },
  { name: "Brian Kamau", idNumber: "20000002", dob: "1999-05-02", phone: "0711000002", experienceYears: 4, gender: "Male" },
  { name: "Chebet Rono", idNumber: "20000003", dob: "2002-07-07", phone: "0711000003", experienceYears: 2 },
  { name: "David Mwangi", idNumber: "20000004", dob: "1998-02-02", phone: "0711000004", experienceYears: 3, salaryExpectation: 60000, gender: "Male" },
  { name: "Esther Wanjiru", idNumber: "20000005", dob: "2001-09-09", phone: "0711000005", experienceYears: 1 }, // too little experience
  { name: "Faith Njeri", idNumber: "20000006", dob: "1980-01-01", phone: "0711000006", experienceYears: 10 }, // too old
];
for (const p of people) {
  const r = await submitCv({ ...base, ...p });
  assert.equal(r.status, 200, JSON.stringify(r.body));
  assert.ok(r.body.ok);
}
log(`${people.length} youth registered through the public web form`);

const dup = await submitCv({ ...base, ...people[0] });
assert.equal(dup.status, 400);
assert.match(dup.body.error, /already registered/);
const invalid = await submitCv({ ...base, name: "One", idNumber: "x", dob: "", phone: "1", consent: true });
assert.equal(invalid.status, 400);
log("duplicate ID and invalid form are rejected");

for (const ns of [`${PROJECT}-default-rtdb`, PROJECT, `${PROJECT}-default`]) {
  const r = await fetch(`${DB}/cvIndex.json?ns=${ns}&shallow=true`, { headers: { Authorization: "Bearer owner" } }).then((r) => r.json());
  if (r && Object.keys(r).length) { NS = ns; break; }
}
console.log(`   (functions use database instance "${NS}")`);

// ── Staff accounts ───────────────────────────────────────────────────────────
const t = Date.now();
const admin = await signUp(`admin${t}@test.dev`);
const employer = await signUp(`employer${t}@test.dev`);
const officer = await signUp(`officer${t}@test.dev`);
const outsider = await signUp(`outsider${t}@test.dev`);
await db("PUT", `staff/${admin.uid}`, "owner", { role: "ADMIN", name: "Admin" });
log("first admin created directly in the database (bootstrap)");

const req = await db("PUT", `staffRequests/${employer.uid}`, employer.token, { name: "Jane Employer", department: "Ministry of Transport", county: "Nairobi" });
assert.equal(req.status, 200);
const selfPromote = await db("PUT", `staff/${employer.uid}`, employer.token, { role: "ADMIN" });
assert.equal(selfPromote.status, 401, "users must not grant themselves a staff role");
log("staff request saved; self-promotion is blocked");

assert.equal((await db("PUT", `staff/${employer.uid}`, admin.token, { role: "EMPLOYER", name: "Jane Employer", department: "Ministry of Transport", county: "Nairobi" })).status, 200);
assert.equal((await db("PUT", `staff/${officer.uid}`, admin.token, { role: "OFFICER", name: "Otieno Officer", county: "Nairobi" })).status, 200);
log("admin approved an employer and an officer");

const viaOfficer = await call("registerYouth", officer.token, { ...base, name: "George Ouma", idNumber: "20000007", dob: "2000-03-03", phone: "0711000007", experienceYears: 5, gender: "Male" });
assert.ok(viaOfficer.cvId);
const mine = await db("GET", `officerRegistrations/${officer.uid}`, officer.token);
assert.equal(Object.keys(mine.body).length, 1);
await assert.rejects(call("registerYouth", employer.token, { ...base, name: "No Way", idNumber: "20000099", dob: "2000-03-03", phone: "0711000099" }), /permission/);
log("officer registered a youth; employers cannot register youth");

assert.equal((await db("GET", "cvs", employer.token)).status, 401);
assert.equal((await db("GET", "cvs", admin.token)).status, 401);
assert.equal((await db("GET", "cvIndex", officer.token)).status, 401);
log("nobody can read raw CVs from the app, not even admins");

// ── Job, ranking, shortlist ──────────────────────────────────────────────────
const job = {
  title: "Driver, County Water Department", department: "Ministry of Transport", description: "Drive the water bowser.",
  positions: 2, county: "Nairobi", location: "Kilimani", latitude: -1.2921, longitude: 36.7900, workType: "On-site",
  salaryMin: 20000, salaryMax: 35000, skills: ["Driving", "First aid"], requiredCertificates: ["Driving licence BCE"],
  minAge: 18, maxAge: 35, minExperience: 2, preferredExperience: 5, minEducation: 2, maxDistanceKm: 30,
  weights: { skills: 30, experience: 40, education: 10, salary: 10, distance: 10 },
  postedBy: employer.uid, postedByName: "Jane Employer", status: "open", postedAt: { ".sv": "timestamp" },
};
assert.equal((await db("PUT", `govJobs/job1`, outsider.token, { ...job, postedBy: outsider.uid })).status, 401);
assert.equal((await db("PUT", `govJobs/job1`, officer.token, { ...job, postedBy: officer.uid })).status, 401);
assert.equal((await db("PUT", `govJobs/job1`, employer.token, job)).status, 200);
assert.equal((await db("PATCH", `govJobs/job1`, employer.token, { ranking: { eligible: 999 } })).status, 401);
log("only an approved employer can post; ranking fields can't be faked");

const ranked = await call("rankCandidates", employer.token, { jobId: "job1" });
assert.equal(ranked.total, 7);
assert.equal(ranked.eligible, 5);
const match = (await db("GET", "matches/job1", employer.token)).body;
const order = Object.values(match.candidates).sort((a, b) => a.rank - b.rank);
assert.ok(!JSON.stringify(match).includes("Achieng"), "ranking must be anonymous");
assert.equal((await db("GET", "matches/job1", officer.token)).status, 401);
log(`ranked: ${ranked.eligible} of ${ranked.total} eligible; list is anonymous and private to the employer`);

const top3 = order.slice(0, 3).map((c) => c.cvId);
const skipSecond = [order[0].cvId, order[2].cvId, order[3].cvId];
await assert.rejects(call("confirmShortlist", employer.token, { jobId: "job1", cvIds: skipSecond }), /reason/);
log("skipping a higher-ranked candidate without a reason is refused");

await call("confirmShortlist", employer.token, { jobId: "job1", cvIds: skipSecond, skipReasons: { [order[1].cvId]: "Did not pass the medical check" } });
const list = (await db("GET", "shortlists/job1", employer.token)).body;
assert.equal(Object.keys(list).length, 3);
assert.ok(Object.values(list).every((e) => e.name && e.phone && e.status === "shortlisted"));
const auditLog = Object.values((await db("GET", "audit/job1", employer.token)).body);
assert.ok(auditLog.some((a) => a.action === "shortlist_confirmed" && JSON.stringify(a.details).includes("medical")));
await assert.rejects(call("rankCandidates", employer.token, { jobId: "job1" }), /locked/);
log("shortlist confirmed with a reason; names revealed; audit log records the skip; ranking now locked");

// ── Interview and outcomes ───────────────────────────────────────────────────
const inv = await call("scheduleInterview", employer.token, {
  jobId: "job1", date: "15 Dec 2026", time: "9:00 AM", venue: "County HQ, Room 4",
  requirements: ["National ID", "Driving licence", "KCSE certificate"], contactPhone: "0700000000",
});
assert.equal(inv.invited, 3);
log("interview scheduled; 3 candidates invited");

const ids = Object.keys(list);
await call("recordOutcome", employer.token, { jobId: "job1", cvId: ids[0], outcome: "hired" });
let jobNow = (await db("GET", "govJobs/job1", employer.token)).body;
assert.equal(jobNow.status, "interviewing");
await call("recordOutcome", employer.token, { jobId: "job1", cvId: ids[1], outcome: "hired" });
await call("recordOutcome", employer.token, { jobId: "job1", cvId: ids[2], outcome: "not_selected" });
jobNow = (await db("GET", "govJobs/job1", employer.token)).body;
assert.equal(jobNow.status, "filled");
assert.equal(jobNow.hiredCount, 2);
log("two hires fill both positions; job marked filled");

const sms = Object.values((await db("GET", "smsOutbox", admin.token)).body);
const types = sms.map((s) => s.type);
for (const ty of ["registered", "shortlisted", "interview", "hired", "not_selected"]) assert.ok(types.includes(ty), `missing ${ty} SMS`);
assert.equal((await db("GET", "smsOutbox", employer.token)).status, 401);
log(`${sms.length} SMS messages logged (not sent: no Africa's Talking key in tests)`);

// ── Reports and map ──────────────────────────────────────────────────────────
const report = await call("govReport", employer.token, {});
assert.equal(report.youth.total, 7);
assert.equal(report.hired.total, 2);
assert.equal(report.jobs.byStatus.filled, 1);
const map = await call("talentMap", officer.token, {});
assert.equal(map.total, 7);
assert.ok(map.cells.every((c) => c.count >= 3), "small groups must be hidden");
const mapForJob = await call("talentMap", employer.token, { jobId: "job1" });
assert.equal(mapForJob.total, 5);
await assert.rejects(call("govReport", outsider.token, {}), /permission/);
log("reports and map work for staff; outsiders are refused");

console.log("\nAll Usawa backend checks passed.");
