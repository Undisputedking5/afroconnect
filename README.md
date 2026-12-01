# AfroConnect

AfroConnect is an Android marketplace that connects African freelancers with clients, locally and globally, and **Usawa**, a fair, merit-based recruitment system that matches youth CVs to national and county government jobs.
It is built with Kotlin, Jetpack Compose (Material 3) and Firebase.

## Features

**Everyone**
- Email sign-up and sign-in, password reset, and a choice of **Client** or **Freelancer** role
- Real-time chat with photo sharing, read receipts, unread badges and online/last-seen status
- In-app notifications for new proposals, hires and reviews
- A map of on-site jobs and nearby freelancers (OpenStreetMap, so no API key is needed)
- Profiles with a photo, about section, links and a profile-completion meter
- Light, dark and system themes
- Change password, log out and delete account

**Freelancers**
- Discover jobs with search, category filters, Urgent/Remote/On-site filters and sorting
- "Recommended for you" jobs that match your skills
- Apply with a cover letter and a bid, or withdraw an application
- Save jobs, and track applications under Active, Hired and Closed
- A portfolio gallery, skills, hourly rate, availability and an optional spot on the map
- Ratings and reviews from clients

**Clients**
- A dashboard with your stats and your active and past jobs
- Post, edit, close, reopen and delete jobs, with budget, currency, work type, location pin, deadline and urgency
- Review proposals, message applicants, and hire with one tap
- Mark a job completed and leave a 1–5★ review, which updates the freelancer's rating
- A talent directory with search, availability and sorting, plus a map view

## Usawa: fair government recruitment for youth

Usawa ("equality" in Swahili) lets national and county government offices hire youth on merit.
Youth register a CV once. Each time an office posts a job, every CV is checked against it, and the
office shortlists the best-matched candidates, with a reason shown for every score.

**How it works**

1. **Youth register** on the public web form (`web/`, hosted at `https://africonnect-ab9c9.web.app`),
   or a **registration officer** registers them in the app. Duplicate national ID numbers are refused,
   and the youth get an SMS confirmation.
2. An **employer** (an HR officer at a ministry or county department) posts a job with:
   - **must-haves**: age range, minimum experience, minimum education and required licences or certificates. Anyone who misses one is not ranked.
   - **weights**: how much skills, experience, education, salary fit and distance count, set with sliders for each job.
3. **Run matching.** The server ranks every eligible youth. The list is **anonymous**: no name,
   gender, ID or phone number until the shortlist is confirmed.
4. **Pick the best N.** The top N are selected for you. If you leave out someone ranked above a person you
   picked, you must give a reason, and it is written to the job's **audit log**.
5. **Confirm the shortlist.** Candidates get an SMS, and you see their names and phone numbers.
6. **Schedule the interview**: date, time, venue and what to bring. Everyone shortlisted gets an SMS.
7. **Record outcomes** (confirmed, attended, hired, reserve, not selected, no-show, withdrew). Hired and
   not-selected candidates get an SMS. The job is marked filled when all positions are hired.
8. **Map and reports:** a map of where eligible youth live, shown as counts per ~5 km area (areas
   with fewer than 3 people are hidden), plus reports of registrations, shortlists and hires by county,
   gender, age and education.

**Fairness rules built into the scoring** (`functions/src/scoring.ts`)
- The same must-haves and weights apply to everyone, and each score is broken down by factor.
- Asking for a lower salary never earns extra points: anyone within the job's pay range gets full salary points.
- Ties go to people who have been shortlisted less often, then to a fixed pseudo-random order, so the same data always gives the same ranking.
- Ranking runs on the server, never on a phone, and is locked once the shortlist is confirmed.

**Roles**

| Role | Can |
|---|---|
| Employer | Post jobs, run matching, shortlist, interview, record outcomes for **their own** jobs |
| Registration officer | Register youth, see their own registrations, map and reports |
| Administrator | Approve or remove staff, see every job, map and reports |

People sign up in the app as **Government staff**, fill in their department and county, and wait for an
administrator to approve them. Nobody can give themselves a role.

**Privacy**
- CVs (`cvs/`) can't be read from the app at all, not even by administrators. Only the Cloud Functions read them.
- Rankings, shortlists and audit logs are readable only by the job's owner and administrators.
- National ID numbers are stored with the CV but de-duplicated through a hash (`cvIndex/`).

### Setting up Usawa (one time)

1. **Upgrade Firebase to the Blaze (pay-as-you-go) plan.** Cloud Functions need it. Pilot-scale use costs very little, and you can set a budget alert.
2. **Deploy the backend, the rules and the web form:**
   ```bash
   npm i -g firebase-tools
   firebase login
   cd functions && npm install && cd ..
   firebase deploy --only functions,database,hosting
   ```
3. **Create the first administrator.** Register in the app (any role), then in the Firebase console
   open **Realtime Database** and add `staff/<your uid>` with `role: "ADMIN"` and `name: "<your name>"`.
   Your uid is shown under **Authentication → Users**. After that you can approve everyone else in the app (**Staff** tab).
4. **SMS (Africa's Talking).** Create `functions/.env` (it is git-ignored, so never commit it):
   ```
   AT_USERNAME=sandbox
   AT_API_KEY=your_api_key
   AT_SENDER_ID=
   ```
   Use `sandbox` with the sandbox key to test for free, then your live username and key for the pilot.
   Redeploy functions after changing it. Until it is set, messages are only written to `smsOutbox/`
   with status `not_sent`, so you can see exactly what would have been sent.

### Usawa data layout

```
staff/{uid}                       role, department, county (written by admins only)
staffRequests/{uid}               pending staff sign-ups
cvs/{cvId}                        youth CVs (Cloud Functions only)
cvIndex/{idHash}                  national ID → CV, prevents duplicates
officerRegistrations/{uid}/{cvId} what each officer registered
govJobs/{jobId}                   job posts: must-haves, weights, status, interview
matches/{jobId}                   latest anonymous ranking
shortlists/{jobId}/{cvId}         confirmed shortlist with contact details and outcome
audit/{jobId}/{id}                every ranking, shortlist, interview and outcome action
smsOutbox/{id}                    every SMS sent or attempted
```

### Testing the backend

```bash
cd functions && npm test          # scoring and validation unit tests
firebase emulators:exec --only auth,database,functions "node functions/test/integration.mjs"
```

The integration test runs the whole flow against local emulators with the real security rules: staff
approval, web and officer registration, duplicates, ranking, the skip-needs-a-reason rule, shortlist,
interview, outcomes, SMS log, reports and map. It runs on every push (`.github/workflows/functions.yml`).

## Download the app (Android)

Every push to `master` builds a signed APK on GitHub Actions and publishes it as the **latest** release:

1. On your phone, open **https://github.com/Undisputedking5/afroconnect/releases/tag/latest**
2. Download `AfroConnect.apk`
3. Open it. If asked, allow your browser to *install unknown apps*.

Builds from other branches are attached to their workflow run as an artifact (**Actions** tab → run → *Artifacts*).
To publish a versioned release, push a tag such as `v2.0.0`.

## Firebase setup (one time)

The app uses the existing Firebase project `africonnect-ab9c9` (`app/google-services.json`). In the Firebase console:

1. **Authentication → Sign-in method**: turn on **Email/Password**.
2. **Realtime Database**: create it if needed, then deploy the rules from this repo.
3. **Storage**: create the default bucket, then deploy the rules.

Deploy the rules with the Firebase CLI:

```bash
npm i -g firebase-tools
firebase login
firebase deploy --only database,storage
```

Or paste `database.rules.json` and `storage.rules` into the console by hand.
**Do not leave the database in test mode**: test mode lets anyone read and write all of your data.

### Data layout

```
users/{uid}                     profile (name, role, skills, rating, location…)
jobs/{jobId}                    job post, with applicants/{uid}: true
proposals/{jobId}/{uid}         cover letter + bid (readable by the job owner and the applicant)
userApplications/{uid}/{jobId}  index of a freelancer's applications
savedJobs/{uid}/{jobId}         bookmarks
chats/{uidA_uidB}/messages      chat messages
conversations/{uid}/{otherUid}  inbox entries
reviews/{freelancerUid}/{id}    client reviews
notifications/{uid}/{id}        in-app notifications
```

Jobs, users and chats created by the earlier version of the app are still read correctly.

## Automated end-to-end test

`.github/workflows/e2e.yml` runs on pull requests and on pushes to `master`. It builds the app pointed at local Firebase emulators, which apply this repo's security rules, so it never touches your real project. It then walks through the whole marketplace flow on an Android emulator: register a client, post a job, register a freelancer, apply, review the proposal, hire, chat and switch to dark theme. The run fails if any step breaks or the app crashes. Screenshots of every step are published to the `ci-screenshots` branch.

## Building locally

Open the project in Android Studio (Ladybug or newer, JDK 21) and run the `app` configuration, or:

```bash
./gradlew assembleDebug
```

## Release signing

CI signs builds with `keystore/debug.keystore`. That key is committed on purpose, so every build installs over the previous one.
**Before publishing on the Google Play Store**, create your own key and keep it secret:

```bash
keytool -genkeypair -v -keystore release.keystore -alias afroconnect -keyalg RSA -keysize 2048 -validity 10000
base64 -w0 release.keystore   # copy the output
```

Add these repository secrets (**Settings → Secrets and variables → Actions**): `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS` and `KEY_PASSWORD`. CI then signs with your key automatically.

Play Store notes: the Play Store does not accept apps whose package name starts with `com.example`.
Choose a real ID such as `com.afroconnect.app`, change `applicationId` in `app/build.gradle.kts`, then register that ID as a new Android app in Firebase and replace `google-services.json` with the one it gives you.

## Project structure

```
app/src/main/java/com/example/africonnect/
├── MainActivity.kt          theme, osmdroid and Firebase setup
├── data/Repository.kt       all Firebase reads and writes
├── model/Models.kt          data classes + tolerant snapshot parsing
├── navigation/NavGraph.kt   routes, role-based bottom navigation
├── screens/                 Auth, Home (Discover / Dashboard / Talent), Jobs, Chat, Profile, Map, Settings…
├── ui/components/           reusable Compose components (cards, chips, avatar, fields…)
├── ui/theme/                colours, typography, shapes (light + dark)
├── util/Utils.kt            time/money/geo formatting, location, preferences
└── viewmodel/               AppViewModel (shared session state), AuthViewModel, ChatViewModel
```
