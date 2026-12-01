/**
 * Usawa matching engine.
 *
 * Two stages:
 *  1. Must-haves (pass/fail): consent, age range, minimum experience, minimum
 *     education and required certificates. Anyone who fails is not ranked.
 *  2. Weighted score (0–100): skills, experience, education, salary fit and
 *     distance, using the weights the employer set for this job.
 *
 * Ties are broken in favour of people who have been shortlisted less often,
 * then by a hash of (jobId, cvId), which is random-looking but reproducible,
 * so the same data always gives the same ranking.
 *
 * Everything here is pure (no Firebase), so it can be unit-tested.
 */
import { createHash } from "crypto";

export const EDUCATION_LEVELS = [
  "None",
  "Primary (KCPE)",
  "Secondary (KCSE)",
  "Certificate",
  "Diploma",
  "Degree",
  "Postgraduate",
] as const;
export const MAX_EDUCATION = EDUCATION_LEVELS.length - 1;

export interface Cv {
  id: string;
  name: string;
  gender: string;
  dob: string; // YYYY-MM-DD
  county: string;
  ward: string;
  education: number; // index into EDUCATION_LEVELS
  experienceYears: number;
  skills: string[];
  certificates: string[];
  salaryExpectation: number; // monthly KES, 0 = not given
  lat: number;
  lng: number;
  consent: boolean;
  active: boolean;
  shortlistCount: number;
}

export interface Weights {
  skills: number;
  experience: number;
  education: number;
  salary: number;
  distance: number;
}

export interface JobCriteria {
  skills: string[];
  requiredCertificates: string[];
  minAge: number; // 0 = no minimum
  maxAge: number; // 0 = no maximum
  minExperience: number;
  preferredExperience: number; // years that earn full experience points
  minEducation: number;
  salaryMin: number;
  salaryMax: number; // 0 = not set
  lat: number;
  lng: number;
  county: string;
  maxDistanceKm: number;
  weights: Weights;
}

export interface ScorePart {
  key: keyof Weights;
  label: string;
  points: number; // points earned (0..max)
  max: number; // this factor's share of 100
  detail: string;
}

export interface Evaluation {
  eligible: boolean;
  failed: string[]; // must-haves this CV failed
  score: number; // 0..100, one decimal
  parts: ScorePart[];
  matchedSkills: string[];
}

export interface RankedCandidate {
  cvId: string;
  rank: number;
  score: number;
  parts: ScorePart[];
  matchedSkills: string[];
  /** What the employer sees before the shortlist is confirmed: no name, gender, ID or phone. */
  summary: {
    ageBand: string;
    education: string;
    experienceYears: number;
    county: string;
    ward: string;
    certificates: string[];
  };
}

export interface RankResult {
  total: number;
  eligible: number;
  failedCounts: Record<string, number>;
  candidates: RankedCandidate[];
}

// ── Helpers ──────────────────────────────────────────────────────────────────

export function norm(s: string): string {
  return s.toLowerCase().replace(/[^a-z0-9+#]+/g, " ").trim();
}

/** True when `have` satisfies `need`: same words, or `have` contains every word of `need`. */
export function skillMatches(need: string, have: string): boolean {
  const n = norm(need);
  const h = norm(have);
  if (!n || !h) return false;
  if (n === h) return true;
  const hw = new Set(h.split(" "));
  return n.split(" ").every((w) => hw.has(w));
}

export function hasSkill(need: string, list: string[]): boolean {
  return list.some((h) => skillMatches(need, h));
}

export function ageOn(dob: string, now: Date): number {
  const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(dob);
  if (!m) return -1;
  const y = +m[1], mo = +m[2], d = +m[3];
  let age = now.getUTCFullYear() - y;
  const beforeBirthday =
    now.getUTCMonth() + 1 < mo || (now.getUTCMonth() + 1 === mo && now.getUTCDate() < d);
  if (beforeBirthday) age--;
  return age;
}

export function ageBand(age: number): string {
  if (age < 0) return "Unknown";
  if (age < 25) return "18–24";
  if (age < 30) return "25–29";
  if (age <= 35) return "30–35";
  return "36+";
}

export function distanceKm(lat1: number, lon1: number, lat2: number, lon2: number): number {
  const r = 6371;
  const rad = (x: number) => (x * Math.PI) / 180;
  const dLat = rad(lat2 - lat1);
  const dLon = rad(lon2 - lon1);
  const a = Math.sin(dLat / 2) ** 2 + Math.cos(rad(lat1)) * Math.cos(rad(lat2)) * Math.sin(dLon / 2) ** 2;
  return r * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
}

const clamp01 = (x: number) => Math.max(0, Math.min(1, x));
const hasPoint = (lat: number, lng: number) => lat !== 0 || lng !== 0;

export function normalizeWeights(w: Weights): Weights {
  const keys: (keyof Weights)[] = ["skills", "experience", "education", "salary", "distance"];
  const vals = keys.map((k) => Math.max(0, Number(w[k]) || 0));
  const sum = vals.reduce((a, b) => a + b, 0);
  const out = {} as Weights;
  keys.forEach((k, i) => (out[k] = sum === 0 ? 100 / keys.length : (vals[i] / sum) * 100));
  return out;
}

// ── Stage 1 + 2 for one CV ───────────────────────────────────────────────────

export function evaluate(cv: Cv, job: JobCriteria, now: Date): Evaluation {
  const failed: string[] = [];
  const age = ageOn(cv.dob, now);

  if (!cv.consent || !cv.active) failed.push("Not available for matching");
  if (job.minAge > 0 && (age < 0 || age < job.minAge)) failed.push(`Younger than ${job.minAge}`);
  if (job.maxAge > 0 && (age < 0 || age > job.maxAge)) failed.push(`Older than ${job.maxAge}`);
  if (cv.experienceYears < job.minExperience) failed.push(`Less than ${job.minExperience} years' experience`);
  if (cv.education < job.minEducation) failed.push(`Below ${EDUCATION_LEVELS[job.minEducation]}`);
  for (const c of job.requiredCertificates) {
    if (!hasSkill(c, cv.certificates) && !hasSkill(c, cv.skills)) failed.push(`Missing ${c}`);
  }

  const w = normalizeWeights(job.weights);
  const parts: ScorePart[] = [];

  // Skills: share of the job's skills found on the CV.
  const matchedSkills = job.skills.filter((s) => hasSkill(s, cv.skills) || hasSkill(s, cv.certificates));
  const skillFrac = job.skills.length === 0 ? 1 : matchedSkills.length / job.skills.length;
  parts.push({
    key: "skills", label: "Skills", max: w.skills, points: w.skills * skillFrac,
    detail: job.skills.length === 0 ? "No specific skills asked for" : `${matchedSkills.length} of ${job.skills.length} skills`,
  });

  // Experience: full points at the preferred number of years.
  const target = Math.max(job.preferredExperience, job.minExperience, 1);
  const expFrac = clamp01(cv.experienceYears / target);
  parts.push({
    key: "experience", label: "Experience", max: w.experience, points: w.experience * expFrac,
    detail: `${cv.experienceYears} yr${cv.experienceYears === 1 ? "" : "s"} (full points at ${target})`,
  });

  // Education: meeting the minimum earns half, the highest level earns all.
  const span = MAX_EDUCATION - job.minEducation;
  const eduFrac = span <= 0 ? 1 : clamp01(0.5 + (0.5 * (cv.education - job.minEducation)) / span);
  parts.push({
    key: "education", label: "Education", max: w.education, points: w.education * eduFrac,
    detail: EDUCATION_LEVELS[Math.max(0, Math.min(MAX_EDUCATION, cv.education))],
  });

  // Salary: anything up to the job's maximum earns full points, so asking for less
  // never helps (no race to the bottom). Above the maximum, points fall off.
  let salFrac = 1;
  let salDetail = "No expectation given";
  if (cv.salaryExpectation > 0) {
    if (job.salaryMax <= 0 || cv.salaryExpectation <= job.salaryMax) {
      salDetail = "Within the job's range";
    } else {
      salFrac = clamp01(1 - (cv.salaryExpectation - job.salaryMax) / job.salaryMax);
      salDetail = `Expects KES ${cv.salaryExpectation.toLocaleString("en-US")}, above the maximum`;
    }
  }
  parts.push({ key: "salary", label: "Salary fit", max: w.salary, points: w.salary * salFrac, detail: salDetail });

  // Distance: full points next to the job, none at the job's max distance.
  let distFrac = 1;
  let distDetail = "Job has no location";
  if (hasPoint(job.lat, job.lng)) {
    if (hasPoint(cv.lat, cv.lng)) {
      const d = distanceKm(job.lat, job.lng, cv.lat, cv.lng);
      const maxKm = job.maxDistanceKm > 0 ? job.maxDistanceKm : 50;
      distFrac = clamp01(1 - d / maxKm);
      distDetail = `About ${Math.round(d)} km away`;
    } else if (job.county && norm(cv.county) === norm(job.county)) {
      distFrac = 0.6;
      distDetail = "Same county (no exact location)";
    } else {
      distFrac = 0.3;
      distDetail = "No exact location";
    }
  }
  parts.push({ key: "distance", label: "Distance", max: w.distance, points: w.distance * distFrac, detail: distDetail });

  const score = Math.round(parts.reduce((a, p) => a + p.points, 0) * 10) / 10;
  parts.forEach((p) => {
    p.points = Math.round(p.points * 10) / 10;
    p.max = Math.round(p.max * 10) / 10;
  });
  return { eligible: failed.length === 0, failed, score, parts, matchedSkills };
}

function tieHash(jobId: string, cvId: string): string {
  return createHash("sha256").update(`${jobId}:${cvId}`).digest("hex");
}

// ── Rank everyone ────────────────────────────────────────────────────────────

export function rank(cvs: Cv[], job: JobCriteria, jobId: string, now: Date, keep = 200): RankResult {
  const failedCounts: Record<string, number> = {};
  const scored: { cv: Cv; ev: Evaluation }[] = [];
  for (const cv of cvs) {
    const ev = evaluate(cv, job, now);
    if (ev.eligible) scored.push({ cv, ev });
    else ev.failed.forEach((f) => (failedCounts[f] = (failedCounts[f] || 0) + 1));
  }
  scored.sort((a, b) =>
    b.ev.score - a.ev.score ||
    a.cv.shortlistCount - b.cv.shortlistCount ||
    tieHash(jobId, a.cv.id).localeCompare(tieHash(jobId, b.cv.id))
  );
  const candidates = scored.slice(0, keep).map(({ cv, ev }, i) => ({
    cvId: cv.id,
    rank: i + 1,
    score: ev.score,
    parts: ev.parts,
    matchedSkills: ev.matchedSkills,
    summary: {
      ageBand: ageBand(ageOn(cv.dob, now)),
      education: EDUCATION_LEVELS[Math.max(0, Math.min(MAX_EDUCATION, cv.education))],
      experienceYears: cv.experienceYears,
      county: cv.county,
      ward: cv.ward,
      certificates: cv.certificates,
    },
  }));
  return { total: cvs.length, eligible: scored.length, failedCounts, candidates };
}

/**
 * Usawa rule for confirming a shortlist: if the employer leaves out someone who
 * ranked above a person they picked, they must give a reason for each one.
 * Returns the cvIds that are missing a reason.
 */
export function skipsNeedingReason(
  ranked: { cvId: string; rank: number }[],
  selected: string[],
  reasons: Record<string, string>
): string[] {
  const sel = new Set(selected);
  const worst = Math.max(0, ...ranked.filter((c) => sel.has(c.cvId)).map((c) => c.rank));
  return ranked
    .filter((c) => c.rank < worst && !sel.has(c.cvId))
    .filter((c) => (reasons[c.cvId] || "").trim().length < 5)
    .map((c) => c.cvId);
}
