/** CV validation, shared by the public web form and officer registration. */
import { createHash } from "crypto";
import { EDUCATION_LEVELS, MAX_EDUCATION, ageOn } from "./scoring";
import { normalizePhone } from "./sms";

export const COUNTIES = [
  "Baringo", "Bomet", "Bungoma", "Busia", "Elgeyo-Marakwet", "Embu", "Garissa", "Homa Bay", "Isiolo",
  "Kajiado", "Kakamega", "Kericho", "Kiambu", "Kilifi", "Kirinyaga", "Kisii", "Kisumu", "Kitui", "Kwale",
  "Laikipia", "Lamu", "Machakos", "Makueni", "Mandera", "Marsabit", "Meru", "Migori", "Mombasa",
  "Murang'a", "Nairobi", "Nakuru", "Nandi", "Narok", "Nyamira", "Nyandarua", "Nyeri", "Samburu", "Siaya",
  "Taita-Taveta", "Tana River", "Tharaka-Nithi", "Trans Nzoia", "Turkana", "Uasin Gishu", "Vihiga",
  "Wajir", "West Pokot",
];

export const GENDERS = ["Female", "Male", "Other", "Prefer not to say"];

export interface CleanCv {
  name: string;
  idNumber: string;
  dob: string;
  gender: string;
  phone: string;
  email: string;
  county: string;
  ward: string;
  education: number;
  experienceYears: number;
  skills: string[];
  certificates: string[];
  salaryExpectation: number;
  lat: number;
  lng: number;
  about: string;
  consent: boolean;
}

export class CvError extends Error {}

const str = (v: unknown, max = 200) => (typeof v === "string" ? v.trim().slice(0, max) : "");
const num = (v: unknown) => {
  const n = typeof v === "number" ? v : parseFloat(String(v ?? "").replace(/,/g, ""));
  return Number.isFinite(n) ? n : 0;
};
const list = (v: unknown): string[] => {
  const raw = Array.isArray(v) ? v : typeof v === "string" ? v.split(",") : [];
  const seen = new Set<string>();
  return raw
    .map((x) => str(x, 60))
    .filter((x) => x && !seen.has(x.toLowerCase()) && seen.add(x.toLowerCase()))
    .slice(0, 30);
};

export function idHash(idNumber: string): string {
  return createHash("sha256").update(`kenya-id:${idNumber}`).digest("hex").slice(0, 40);
}

export function validateCv(input: Record<string, unknown>, now = new Date()): CleanCv {
  const name = str(input.name, 80);
  const idNumber = str(input.idNumber, 12).replace(/\s/g, "");
  const dob = str(input.dob, 10);
  const phone = normalizePhone(str(input.phone, 20));
  const county = COUNTIES.find((c) => c.toLowerCase() === str(input.county).toLowerCase()) || "";
  const gender = GENDERS.find((g) => g.toLowerCase() === str(input.gender).toLowerCase()) || "Prefer not to say";
  const education = Math.round(num(input.education));
  const age = ageOn(dob, now);

  if (name.split(/\s+/).length < 2) throw new CvError("Enter your full name (first and last name)");
  if (!/^\d{6,10}$/.test(idNumber)) throw new CvError("Enter a valid national ID number (digits only)");
  if (age < 0) throw new CvError("Enter your date of birth as YYYY-MM-DD");
  if (age < 16 || age > 70) throw new CvError("Check your date of birth");
  if (!phone) throw new CvError("Enter a valid Kenyan phone number, e.g. 0712 345 678");
  if (!county) throw new CvError("Choose your county");
  if (education < 0 || education > MAX_EDUCATION) throw new CvError("Choose your education level");
  if (input.consent !== true) throw new CvError("You must agree to be considered for jobs");

  const email = str(input.email, 120);
  const lat = num(input.lat);
  const lng = num(input.lng);
  return {
    name, idNumber, dob, gender, phone, county,
    email: /^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(email) ? email : "",
    ward: str(input.ward, 60),
    education,
    experienceYears: Math.max(0, Math.min(50, Math.round(num(input.experienceYears) * 10) / 10)),
    skills: list(input.skills),
    certificates: list(input.certificates),
    salaryExpectation: Math.max(0, Math.round(num(input.salaryExpectation))),
    lat: Math.abs(lat) <= 90 ? lat : 0,
    lng: Math.abs(lng) <= 180 ? lng : 0,
    about: str(input.about, 600),
    consent: true,
  };
}

export { EDUCATION_LEVELS };
