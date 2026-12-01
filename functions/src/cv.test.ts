import { test } from "node:test";
import assert from "node:assert/strict";
import { validateCv, CvError } from "./cv";
import { normalizePhone } from "./sms";

const now = new Date(Date.UTC(2026, 11, 1));
const good = {
  name: "Achieng Otieno", idNumber: "12345678", dob: "2001-03-04", gender: "female", phone: "0712 345 678",
  county: "kisumu", ward: "Kondele", education: 2, experienceYears: "3", skills: "Driving, first aid, driving",
  certificates: ["Driving licence BCE"], salaryExpectation: "25,000", consent: true,
};

test("phone numbers are normalised to +254", () => {
  assert.equal(normalizePhone("0712345678"), "+254712345678");
  assert.equal(normalizePhone("+254 112 345 678"), "+254112345678");
  assert.equal(normalizePhone("254712345678"), "+254712345678");
  assert.equal(normalizePhone("712345678"), "+254712345678");
  assert.equal(normalizePhone("0812345678"), null);
  assert.equal(normalizePhone("12345"), null);
});

test("a good CV is cleaned up", () => {
  const cv = validateCv(good, now);
  assert.equal(cv.phone, "+254712345678");
  assert.equal(cv.county, "Kisumu");
  assert.equal(cv.gender, "Female");
  assert.deepEqual(cv.skills, ["Driving", "first aid"]);
  assert.equal(cv.salaryExpectation, 25000);
  assert.equal(cv.experienceYears, 3);
});

test("bad CVs are rejected with a clear message", () => {
  const bad = (over: Record<string, unknown>, msg: RegExp) =>
    assert.throws(() => validateCv({ ...good, ...over }, now), (e: unknown) => e instanceof CvError && msg.test((e as Error).message));
  bad({ name: "Achieng" }, /full name/);
  bad({ idNumber: "12AB" }, /ID number/);
  bad({ dob: "04/03/2001" }, /YYYY-MM-DD/);
  bad({ dob: "2015-01-01" }, /date of birth/);
  bad({ phone: "123" }, /phone/);
  bad({ county: "Atlantis" }, /county/);
  bad({ consent: false }, /agree/);
  bad({ consent: "true" }, /agree/);
});
