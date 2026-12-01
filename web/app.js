// Public CV registration form. Posts to the submitCv Cloud Function, which
// validates everything again, rejects duplicate ID numbers and sends an SMS.
(function () {
  "use strict";

  // Served from Firebase Hosting, /api/submitCv is rewritten to the function.
  // Anywhere else (e.g. opening the file locally), call the function directly.
  var PROJECT = "africonnect-ab9c9";
  var onHosting = /\.(web\.app|firebaseapp\.com)$/.test(location.hostname);
  var ENDPOINT = onHosting ? "/api/submitCv"
    : location.hostname === "localhost" || location.hostname === "127.0.0.1"
      ? "http://127.0.0.1:5001/" + PROJECT + "/us-central1/submitCv"
      : "https://us-central1-" + PROJECT + ".cloudfunctions.net/submitCv";

  var COUNTIES = ["Baringo", "Bomet", "Bungoma", "Busia", "Elgeyo-Marakwet", "Embu", "Garissa", "Homa Bay", "Isiolo",
    "Kajiado", "Kakamega", "Kericho", "Kiambu", "Kilifi", "Kirinyaga", "Kisii", "Kisumu", "Kitui", "Kwale",
    "Laikipia", "Lamu", "Machakos", "Makueni", "Mandera", "Marsabit", "Meru", "Migori", "Mombasa",
    "Murang'a", "Nairobi", "Nakuru", "Nandi", "Narok", "Nyamira", "Nyandarua", "Nyeri", "Samburu", "Siaya",
    "Taita-Taveta", "Tana River", "Tharaka-Nithi", "Trans Nzoia", "Turkana", "Uasin Gishu", "Vihiga",
    "Wajir", "West Pokot"];

  var form = document.getElementById("cv");
  var errorBox = document.getElementById("error");
  var submitBtn = document.getElementById("submit");
  var county = document.getElementById("county");
  var coords = { lat: 0, lng: 0 };

  COUNTIES.forEach(function (c) {
    var o = document.createElement("option");
    o.textContent = c;
    county.appendChild(o);
  });

  // Latest allowed birthday: 16 years ago.
  var dob = form.elements.dob;
  var max = new Date();
  max.setFullYear(max.getFullYear() - 16);
  dob.max = max.toISOString().slice(0, 10);

  document.getElementById("locate").addEventListener("click", function () {
    var status = document.getElementById("locStatus");
    status.hidden = false;
    if (!navigator.geolocation) { status.textContent = "Your browser can't share location. That's fine, county and ward are enough."; return; }
    status.textContent = "Finding your location…";
    navigator.geolocation.getCurrentPosition(function (p) {
      coords = { lat: +p.coords.latitude.toFixed(5), lng: +p.coords.longitude.toFixed(5) };
      status.textContent = "✓ Location added. It's only used to measure distance to jobs and is never shown to anyone.";
    }, function () {
      status.textContent = "Couldn't get your location. That's fine, county and ward are enough.";
    }, { enableHighAccuracy: false, timeout: 15000, maximumAge: 600000 });
  });

  function showError(msg, field) {
    errorBox.textContent = msg;
    errorBox.hidden = false;
    Array.prototype.forEach.call(form.elements, function (el) { el.removeAttribute && el.removeAttribute("aria-invalid"); });
    if (field) { field.setAttribute("aria-invalid", "true"); field.focus(); }
    errorBox.scrollIntoView({ behavior: "smooth", block: "center" });
  }

  function check(f) {
    var e = f.elements;
    if (e.name.value.trim().split(/\s+/).length < 2) return ["Enter your full name (first and last name)", e.name];
    if (!/^\d{6,10}$/.test(e.idNumber.value.trim())) return ["Enter a valid national ID number (digits only)", e.idNumber];
    if (!e.dob.value) return ["Enter your date of birth", e.dob];
    if (e.phone.value.replace(/\D/g, "").length < 9) return ["Enter a valid phone number, e.g. 0712 345 678", e.phone];
    if (!e.county.value) return ["Choose your county", e.county];
    if (!e.consent.checked) return ["Tick the box to agree to be matched to jobs", e.consent];
    return null;
  }

  form.addEventListener("submit", function (ev) {
    ev.preventDefault();
    var problem = check(form);
    if (problem) { showError(problem[0], problem[1]); return; }
    errorBox.hidden = true;

    var e = form.elements;
    var list = function (s) { return s.split(",").map(function (x) { return x.trim(); }).filter(Boolean); };
    var body = {
      name: e.name.value.trim(), idNumber: e.idNumber.value.trim(), dob: e.dob.value, gender: e.gender.value,
      phone: e.phone.value.trim(), email: e.email.value.trim(), county: e.county.value, ward: e.ward.value.trim(),
      education: +e.education.value, experienceYears: +e.experienceYears.value || 0,
      skills: list(e.skills.value), certificates: list(e.certificates.value),
      salaryExpectation: +e.salaryExpectation.value || 0, about: e.about.value.trim(),
      lat: coords.lat, lng: coords.lng, consent: e.consent.checked, website: e.website.value,
    };

    submitBtn.disabled = true;
    submitBtn.textContent = "Registering…";
    fetch(ENDPOINT, { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body) })
      .then(function (r) { return r.json().catch(function () { return { ok: false, error: "The server didn't respond properly. Try again." }; }); })
      .then(function (res) {
        if (!res.ok) throw new Error(res.error || "Couldn't register. Try again.");
        document.getElementById("ref").textContent = res.ref;
        form.hidden = true;
        document.getElementById("done").hidden = false;
        window.scrollTo({ top: 0, behavior: "smooth" });
      })
      .catch(function (err) {
        showError(err && err.message && err.message !== "Failed to fetch" ? err.message : "No connection. Check your internet and try again.");
      })
      .then(function () {
        submitBtn.disabled = false;
        submitBtn.textContent = "Register my CV";
      });
  });
})();
