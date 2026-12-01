import { test } from "node:test";
import assert from "node:assert/strict";
import { Cv, JobCriteria, ageOn, evaluate, rank, skillMatches, skipsNeedingReason, normalizeWeights } from "./scoring";

const now = new Date(Date.UTC(2026, 11, 1));

function cv(over: Partial<Cv> = {}): Cv {
  return {
    id: "cv1", name: "Test Person", gender: "Female", dob: "2000-06-15", county: "Nairobi", ward: "Kilimani",
    education: 2, experienceYears: 3, skills: ["Driving", "First aid"], certificates: ["Driving licence BCE"],
    salaryExpectation: 25000, lat: 0, lng: 0, consent: true, active: true, shortlistCount: 0, ...over,
  };
}

function job(over: Partial<JobCriteria> = {}): JobCriteria {
  return {
    skills: ["Driving", "First aid"], requiredCertificates: ["Driving licence BCE"],
    minAge: 18, maxAge: 35, minExperience: 2, preferredExperience: 5, minEducation: 2,
    salaryMin: 20000, salaryMax: 30000, lat: 0, lng: 0, county: "Nairobi", maxDistanceKm: 50,
    weights: { skills: 40, experience: 30, education: 10, salary: 10, distance: 10 }, ...over,
  };
}

test("age is computed on the right side of the birthday", () => {
  assert.equal(ageOn("2000-12-01", now), 26);
  assert.equal(ageOn("2000-12-02", now), 25);
  assert.equal(ageOn("bad", now), -1);
});

test("skill matching needs every word of the required skill", () => {
  assert.ok(skillMatches("Driving licence BCE", "driving licence bce"));
  assert.ok(skillMatches("driving", "Driving licence BCE"));
  assert.ok(!skillMatches("driving licence", "driving"));
  assert.ok(!skillMatches("c", "accounting"));
});

test("must-haves filter people out with reasons", () => {
  const e = evaluate(cv({ experienceYears: 1, certificates: [], dob: "1985-01-01" }), job(), now);
  assert.equal(e.eligible, false);
  assert.ok(e.failed.includes("Less than 2 years' experience"));
  assert.ok(e.failed.includes("Missing Driving licence BCE"));
  assert.ok(e.failed.includes("Older than 35"));
});

test("no consent means never matched", () => {
  assert.equal(evaluate(cv({ consent: false }), job(), now).eligible, false);
});

test("asking for less salary than the maximum gives no advantage", () => {
  const cheap = evaluate(cv({ salaryExpectation: 10000 }), job(), now).score;
  const fair = evaluate(cv({ salaryExpectation: 30000 }), job(), now).score;
  const high = evaluate(cv({ salaryExpectation: 45000 }), job(), now).score;
  assert.equal(cheap, fair);
  assert.ok(high < fair);
});

test("weights decide what matters", () => {
  const expert = cv({ id: "a", experienceYears: 8, skills: ["Driving"] });
  const allSkills = cv({ id: "b", experienceYears: 2 });
  const skillsHeavy = rank([expert, allSkills], job({ weights: { skills: 90, experience: 10, education: 0, salary: 0, distance: 0 } }), "j", now);
  const expHeavy = rank([expert, allSkills], job({ weights: { skills: 10, experience: 90, education: 0, salary: 0, distance: 0 } }), "j", now);
  assert.equal(skillsHeavy.candidates[0].cvId, "b");
  assert.equal(expHeavy.candidates[0].cvId, "a");
});

test("score parts add up to the total and weights normalise to 100", () => {
  const e = evaluate(cv(), job(), now);
  const sum = e.parts.reduce((a, p) => a + p.points, 0);
  assert.ok(Math.abs(sum - e.score) < 0.3);
  const w = normalizeWeights({ skills: 1, experience: 1, education: 0, salary: 0, distance: 0 });
  assert.equal(w.skills, 50);
  const zero = normalizeWeights({ skills: 0, experience: 0, education: 0, salary: 0, distance: 0 });
  assert.equal(zero.skills, 20);
});

test("closer candidates score higher on distance", () => {
  const j = job({ lat: -1.2921, lng: 36.8219, weights: { skills: 0, experience: 0, education: 0, salary: 0, distance: 100 } });
  const near = evaluate(cv({ lat: -1.30, lng: 36.82 }), j, now).score;
  const far = evaluate(cv({ lat: -0.09, lng: 34.77 }), j, now).score; // Kisumu
  assert.ok(near > 90);
  assert.equal(far, 0);
});

test("ties go to people shortlisted less often, then a stable order", () => {
  const a = cv({ id: "a", shortlistCount: 2 });
  const b = cv({ id: "b", shortlistCount: 0 });
  const r = rank([a, b], job(), "j", now);
  assert.deepEqual(r.candidates.map((c) => c.cvId), ["b", "a"]);
  const c1 = rank([cv({ id: "x" }), cv({ id: "y" })], job(), "job1", now).candidates.map((c) => c.cvId);
  const c2 = rank([cv({ id: "y" }), cv({ id: "x" })], job(), "job1", now).candidates.map((c) => c.cvId);
  assert.deepEqual(c1, c2);
});

test("ranking hides names and counts why people failed", () => {
  const r = rank([cv({ id: "ok" }), cv({ id: "no", experienceYears: 0 })], job(), "j", now);
  assert.equal(r.total, 2);
  assert.equal(r.eligible, 1);
  assert.equal(r.failedCounts["Less than 2 years' experience"], 1);
  assert.ok(!JSON.stringify(r.candidates).includes("Test Person"));
  assert.ok(!JSON.stringify(r.candidates).includes("Female"));
});

test("skipping a higher-ranked candidate needs a reason", () => {
  const ranked = [1, 2, 3, 4].map((n) => ({ cvId: `c${n}`, rank: n }));
  assert.deepEqual(skipsNeedingReason(ranked, ["c1", "c2", "c3"], {}), []);
  assert.deepEqual(skipsNeedingReason(ranked, ["c1", "c3", "c4"], {}), ["c2"]);
  assert.deepEqual(skipsNeedingReason(ranked, ["c1", "c3", "c4"], { c2: "Failed the medical check" }), []);
  assert.deepEqual(skipsNeedingReason(ranked, ["c1", "c3", "c4"], { c2: "no" }), ["c2"]);
});
