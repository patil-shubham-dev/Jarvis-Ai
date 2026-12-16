# Mobile Control Behaviour

Status: agreed product behaviour for the Android computer-use agent.
Last updated: 2026-12-15.
Applies to: Android app (`app/`), backend agent loop, accessibility service, overlay service.

This document is the source of truth for how Jarvis should control an Android
phone. It covers what is allowed to happen automatically, what must wait for
the user, how the user can tell what Jarvis is doing, and what "version 1
works" means. It is written to be implementable without re-reading the
original design discussion.

The target experience is a Codex-style universal computer-use agent adapted to Android:
Jarvis sees the screen, decides one action at a time, performs it, checks the
result, and keeps going until the task is done — with clear visual feedback
and hard stops around sensitive actions.

---

## 1. Decisions at a glance

| Area | Decision |
|---|---|
| Control method | Standard Android permissions only: accessibility, screen capture, overlay. No root, no PC, no ADB/Shizuku in v1. |
| Autonomy | Full auto for safe actions. Every risky action waits for explicit one-time approval. |
| Observation | Accessibility tree first; on-device OCR/vision fallback when the tree is missing, ambiguous, canvas-based, or visually important. |
| App scope | One generic screen loop for any app, plus tested per-app skills as faster and more reliable paths. |
| Approvals | One-time **Approve / Edit / Cancel** card. No "always allow". |
| Privacy | Screen text and occasional screenshots may go to the configured cloud AI, with sensitive-screen exclusions. |
| Visual language | Glowing screen border, action cursor, and a small Jarvis logo bubble. |
| Voice | Silent during routine steps. Speaks for questions, approvals, blockers, and important messages. |
| Human takeover | Pause immediately, offer Resume / Stop, re-read the screen before resuming. |
| Failure | Two retries per step, then hand back after 15 steps or 2 minutes without progress. |
| History | Local-only task history, 7-day retention, screenshots opt-in, clear button. |
| Knowledge | Encrypted local memory first; scoped Notion MCP retrieval and approved writes. |
| V1 proof | WhatsApp message, system setting change, Spotify playback, and Instagram enquiry triage. |

---

## 2. Control method and permissions

Jarvis uses only public Android capabilities.

| Capability | Android mechanism | Used for |
|---|---|---|
| Read UI | Accessibility service | Screen text, buttons, fields, app identity |
| Act | Accessibility gestures and node actions | Tap, long-press, type, scroll, back, home |
| See pixels | MediaProjection screen capture | Vision fallback when the UI tree is empty or unclear |
| Draw feedback | `SYSTEM_ALERT_WINDOW` overlay | Glowing border, cursor, Jarvis bubble, approval card |
| Stay alive | Foreground service + notification | Keep the task running while the user is in other apps |

### Requirements

- The phone must be **unlocked and awake**. Jarvis does not control a locked or
  powered-off screen.
- Accessibility service and overlay permission must be enabled. Screen capture
  requires the user's one-time system consent.
- Android 8.0+ (`minSdk 26`); current target is Android 14 (`targetSdk 34`).
- An internet connection is required while the cloud AI is deciding steps.

### Explicit non-goals for v1

- No root.
- No ADB, Shizuku, or desktop-side helper.
- No lock-screen control.
- No unattended or scheduled operation while the user is away.

Shizuku/ADB can be evaluated later only if a real, required app refuses to work
through accessibility. It is not part of the first version.

### Onboarding

The app must explain each permission in plain language before sending the user
to system settings, and must show the live status of each permission. If a
permission is missing when a task starts, Jarvis explains what is missing and
stops — it never pretends to work.

---

## 3. The control loop

Every task runs the same loop:

1. **Observe** — read the current screen's accessibility tree, the foreground
   app, and the difference from the previous screen.
2. **Think** — ask the AI for exactly one next action, with a short reason.
3. **Act** — perform that one action through the accessibility service.
4. **Verify** — compare the screen after the action with the expected result.
5. Repeat until the goal is reached, the user stops it, or a stop condition in
   section 9 is hit.

### Observation rules

- Prefer the accessibility tree: it is faster, cheaper, and more reliable for
  ordinary apps.
- Take a screenshot only when:
  - the tree is empty or nearly empty,
  - the target is drawn on a canvas (games, video, custom UI), or
  - the text description is ambiguous and vision would resolve it.
- Do not send the whole display by default. Crop to the active app window and
  exclude the status bar, notifications, and keyboard area where possible.
- Never capture a screen classified as sensitive (section 7).

---

## 4. Autonomy and approval gates

### Actions that may run automatically

These are safe, reversible, or read-only:

- Opening and navigating apps.
- Reading the screen, scrolling, tapping ordinary controls.
- Typing into non-sensitive fields (typing a message is allowed; **sending** it
  is not).
- Searching the web.
- Playing, pausing, or skipping media.
- Setting a local alarm, timer, or reminder.
- Creating a local calendar event **without attendees**.
- Adjusting volume or brightness.

### Actions that always require approval

All of these must show the approval card and wait:

- Sending a message, email, post, or comment.
- Placing a phone call.
- Paying, buying, transferring money, or confirming a payment.
- Deleting or wiping files, chats, photos, or app data.
- Changing passwords, security settings, or account details.
- Installing or uninstalling apps.
- Changing important settings: Wi-Fi, Bluetooth, mobile data, location,
  permissions, Do Not Disturb, battery/security settings.
- Adding attendees or sending invites from a calendar event.

When in doubt, ask. A false pause is annoying; an unauthorised message or
payment is not recoverable.

### Approval card

The card must show:

- What Jarvis is about to do, in one plain sentence.
- The app and the exact target (contact, account, setting, file).
- The exact content when relevant (for example, the full message text).
- Whether the action can be undone.

Buttons:

- **Approve** — perform this one action, once.
- **Edit** — change the text, recipient, or target before approving. If the
  action cannot be edited safely (for example, a payment), only Approve and
  Cancel are shown.
- **Cancel** — do not perform the action; pause the task and ask what to change.

Rules:

- Approval is **one-time**. There is no "always allow" and no blanket approval
  for the rest of the task.
- Never auto-approve after a timeout. Jarvis waits.
- If the screen changes while the card is open, re-check the target before
  acting; if it no longer matches, cancel and re-plan.
- If the overlay cannot be displayed (for example, over a secure system
  screen), fall back to a high-priority notification with the same choices.

> **Implementation status (2026-12-09):** the overlay card is built. If it
> cannot be shown, a high-priority notification with Approve / Edit / Cancel is
> posted instead. If notifications are also unavailable, the task stops and says
> so. It does **not** auto-approve.

### Hard safety rules

- **Never type a password, PIN, pattern, or one-time code.** If one is needed,
  pause and hand the phone to the user.
- **Never read aloud or log** passwords, card numbers, or message bodies.
- **Never bypass** a system permission dialog or a lock screen.
- **Never continue** a financial, security, or account action without a fresh
  approval, even if a similar action was approved earlier.

---

## 5. Visual language: "Jarvis is in control"

Three indicators work together. They are drawn as overlay windows, never
intercept normal touches (except the approval card and its buttons), and are
excluded from Jarvis's own screenshots.

### 5.1 Glowing border

A thin animated glow around the screen edge shows that Jarvis has control.

| State | Border |
|---|---|
| Working | Calm animated glow (theme accent colour) |
| Waiting for approval | Steady amber pulse |
| Paused / user takeover | Dim amber, no animation |
| Blocked / error | Red |
| Completed | Brief green confirmation, then fades |

The border must not cover system bars, the keyboard, or interactive controls.
It should respect the system "reduce motion" setting.

### 5.2 Action cursor

- A small dot or ring moves to the target before Jarvis acts.
- A tap produces a short ripple at the exact point.
- A swipe leaves a brief trail from start to end.
- Typing shows a caret marker on the field being filled.
- The cursor is visible for roughly 0.6–0.9 seconds before the action, so the
  user can see what is about to happen.
- The cursor is visual only; it must not block the tap it is illustrating.

### 5.3 Jarvis bubble

A small floating bubble with the Jarvis logo and one line of text.

- Shows routine status ("Opening WhatsApp…", "Looking for the send button…").
- Expands into the approval card when permission is needed.
- Shows the question and suggested answers when Jarvis needs input.
- Is draggable so it does not cover the control the user needs.
- Never covers the top of the screen or the keyboard for long periods.

The bubble is the primary place for text. Voice is secondary (section 6).

---

## 6. Voice and communication

Jarvis is **silent during routine work**. Step narration is shown in the bubble,
not spoken.

Jarvis speaks when:

- it needs to ask the user a question,
- it needs approval for a risky action,
- it is blocked, confused, or handing control back,
- it needs to tell the user something important,
- the user asks Jarvis a question before or during the task,
- the task finishes with a result worth announcing.

It must not speak:

- every tap, scroll, or status change,
- passwords, one-time codes, card numbers, or full message bodies,
- when the phone is on silent or Do Not Disturb (show text instead).

If the user asks a question mid-task, Jarvis answers briefly and continues only
if the answer does not change the goal. If the question implies a change or a
stop, it pauses and confirms.

---

## 7. Privacy and sensitive screens

### Data that may leave the phone

To decide the next step, Jarvis may send the configured cloud AI:

- the current screen's accessibility text and element list,
- the foreground app identity,
- a screenshot only when the text is insufficient.

The user is told this during onboarding. The glowing border and bubble are the
live "Jarvis is watching" indicator. Nothing is captured or uploaded when no
task is running.

### Sensitive screens

Jarvis must automatically pause, stop reading, and stop capturing when it
detects:

- banking, payment, and financial apps,
- password managers and credential screens,
- system password, PIN, pattern, or biometric prompts,
- one-time-code and two-factor screens,
- checkout and card-entry screens.

On these screens:

- the border turns amber/red and the bubble says it paused for privacy,
- no screenshot is taken, stored, or uploaded,
- no password or code is typed,
- the user completes the step and then chooses Resume.

Detection uses a maintained package list plus password-field and screen
keywords. When detection is uncertain, pause.

### History and logs

- Task history and logs are stored **on the phone only**.
- Screenshots in history are opt-in; the default is text steps only.
- History is automatically deleted after **7 days**.
- The user can clear all history at any time and delete a single task.
- Sensitive-screen moments are never recorded.
- API keys, passwords, and one-time codes never appear in logs.

Cloud-provider retention and training rules are governed by the configured
provider's policy, not by Jarvis. The app must not claim otherwise.

---

## 8. Human takeover, pause, resume, and stop

### Pause triggers

Jarvis pauses when:

- it detects a human tap or scroll that it did not perform,
- the user switches to another app,
- the user presses the overlay's Pause button,
- the screen locks, a call arrives, or a system dialog takes over,
- a sensitive screen is detected.

Android cannot reliably report every touch while another app is in front. The
practical detection above is the supported behaviour; the app must not claim
perfect touch detection.

### Paused state

- The current action finishes; Jarvis does not interrupt a gesture halfway.
- The border dims, the bubble says "Paused", and the orb shows **Resume** and
  **Stop**.
- No further actions are taken until the user chooses.

### Resume

Resume must:

1. Re-read the current screen from scratch.
2. Recompute the next step against the original goal.
3. Continue from the current state — never replay a stale action blindly.

If the screen no longer matches the task, Jarvis explains the change and asks
whether to continue or stop.

### Stop

Stop cancels the task immediately, returns to Jarvis, and shows a short summary:
what was completed, where it stopped, and anything the user should check.

### If the user starts a new task while one is running

Jarvis asks whether to **replace** the current task or **wait**. It never runs
two control loops at the same time. (Final wording to be decided in open
questions.)

---

## 9. Failure handling

| Situation | Behaviour |
|---|---|
| Action produces no visible change | Retry with a different approach, up to 2 times for that step. |
| Same screen and same action repeat | Detect the loop and stop early. |
| Task exceeds 15 steps | Stop and hand back with an explanation. |
| No progress for 2 minutes | Stop and hand back. |
| Accessibility or overlay permission missing | Explain which permission, open the right settings screen, stop. |
| Network unavailable | Pause, retry briefly, then hand back. |
| App crashes or shows an unexpected dialog | Pause and ask before continuing. |
| Approval denied | Do not perform the action; pause and ask what to change. |

The hand-back message is always plain language: what Jarvis tried, what it
could not do, and what the user can do next. Never leave the user staring at a
frozen border.

---

## 10. Local task history

Each task records:

- the original goal,
- the final outcome and step count,
- timestamps,
- an optional screenshot of the completed screen, only if the user enabled
  screenshots and the screen is not sensitive.

Retention: 7 days, then automatic deletion. The user can clear everything or
delete one task. History is never uploaded or synced. Sensitive-screen steps
are excluded entirely.

> **Implementation note (2026-12-09):** per-step text is not stored yet. Step
> descriptions can contain message bodies, so v1 stores a step count instead.
> Screenshot capture happens once at completion and is skipped on sensitive
> screens.

The history exists to answer "what did Jarvis actually do?" and to debug failed
tasks without guessing.

---

## 11. Version 1 acceptance scenarios

Version 1 is considered working when these four tasks pass on a real phone,
with the screen unlocked and the required permissions enabled.

### Task 1 — Communication (approval required)

> "Send a WhatsApp message to <test contact> saying I'm running late."

Pass criteria:

- WhatsApp opens and the correct contact is found.
- The exact message is typed but **not sent**.
- The approval card shows the contact and the full message.
- Cancel sends nothing; Edit changes the text; Approve sends once.
- Jarvis confirms the message appears in the chat.

### Task 2 — System setting (generic loop + approval)

> "Turn on battery saver." (Fallback if the device does not expose it:
> "Connect to my home Wi-Fi.")

Pass criteria:

- Jarvis navigates Settings using the generic screen loop, not a hardcoded
  script.
- The approval card names the exact setting and change.
- The setting is changed only after approval.
- Jarvis verifies the new state and reports it.

### Task 3 — Media (no approval)

> "Open Spotify and play <song>."

Pass criteria:

- Spotify opens, the song is found, and playback starts.
- No approval is requested for playback.
- Jarvis verifies that playback is active.

### Task 4 — Instagram enquiry triage (read, classify, then approval)

> "Check my Instagram DMs for product enquiries and company collaboration requests, list the relevant ones here, and ask whether I want to reply."

Pass criteria:

- Instagram opens and the correct account and inbox are verified.
- Unread conversations are inspected without sending, reacting, or changing message state.
- Product enquiries and company collaboration requests are separated from unrelated or ambiguous messages.
- Each result includes the sender, topic, concise summary, confidence, and a navigation reference when available.
- Jarvis asks whether to draft replies; it never sends a reply as part of triage.
- A reply draft shows the exact recipient and content, and sending requires fresh approval.
- Jarvis verifies each approved send and reports failures without claiming success.

### Negative tests

- Deny approval → nothing is sent or changed.
- Touch the phone mid-task → Jarvis pauses; Resume re-reads the screen.
- Open a banking app → Jarvis pauses, shows the privacy message, captures nothing.
- Disable accessibility → Jarvis explains and stops instead of crashing.
- Lose the network mid-task → Jarvis pauses, retries, then hands back.
- Ask Jarvis a question mid-task → it answers without losing the task, unless
  the answer changes the goal.

---

## 12. Current implementation vs target

This is an honest gap list so future work does not assume something exists.

| Capability | Today | Needed |
|---|---|---|
| Accessibility read/click/type/scroll/back/home | Exists in `JarvisAccessibilityService` | Harden selectors and verification |
| Observe → think → act loop, 15-step cap | Exists in `PlannerAgent`; `TaskLimits` enforces 15 steps, 2 retries per action, and 2 minutes without progress, then hands back | Tune limits from real-device runs |
| Screenshot / vision fallback | `ScreenCaptureService` and `LocalVisionEngine` exist; the accessibility screenshot path is blocked on sensitive screens | Verify integration and tree-first policy |
| Per-app shortcuts | WhatsApp, Instagram, Email, Calendar, Settings, Spotify agents | Keep as fast paths; fall back to generic loop |
| Floating orb, status, timeline, swipe trail | Exists in `JarvisOverlayService`, with Pause / Resume / Stop controls shown while a task runs | Add the animated glow and reduced-motion handling |
| Glowing screen border | A basic execution border exists and takes orb state colours | Animated glow, reduced-motion handling, system-bar avoidance |
| Action cursor with pre-action preview and ripple | Partial (`ExecutionVisualizerView` has tap and trail drawing) | Add target preview before acting and a typing caret |
| Logo bubble with questions and approvals | Status bubble exists; approval/privacy card is built | Add the Jarvis logo, expand/collapse, and question answers |
| Approval gates | Built: `SafetyEngine` classifies actions and `ApprovalGate` suspends for one-time Approve / Edit / Cancel. Overlay card first, notification fallback second, stop if neither is available | Add per-app selector precision |
| Sensitive-screen detection and privacy pause | Built: `SensitiveScreenDetector` pauses on bank/payment/password-manager packages, password fields, PIN/OTP/card prompts. Screenshots, taps, swipes, and typing are refused while sensitive | Expand the package list and keep it current |
| Human takeover detection | Built with practical signals: unowned tap/scroll, app switch, screen-off, and the overlay Pause button. Resume re-reads the whole screen and re-plans; Stop is always on the orb | Improve detection where Android exposes more signals |
| Local task history with retention | Built: Room storage, opt-in screenshots, 7-day cleanup, per-task delete, clear-all, and a history screen in Settings | Store per-step detail without persisting sensitive content |
| Voice rules | Voice toggle exists | Speak only for questions, approvals, blockers, important messages |

### What the approval gate currently covers

- High-level sending tools: `send_whatsapp` and `communication` with
  `whatsapp`, `sms`, `email`, or similar types. The card shows the recipient
  and the full message, and the message can be edited before approval.
- Low-level clicks whose label contains a risky term: payments, deletions,
  account/security, calls, sending/publishing, app installs, and important
  settings changes. These cards show the label but cannot edit it.
- Settings clicks are only treated as changes when the foreground app is
  Settings or the label contains an explicit action verb. A chat message that
  mentions "Wi-Fi" does not trigger a card.
- Unknown tools and blind coordinate taps (`tap_at`) ask rather than run. A
  coordinate tap has no label, so Jarvis cannot verify what it will hit.
- Internal status posts, opening apps, playing media, scrolling, labeled
  clicks, typing into ordinary fields, and screen observation run
  automatically.
- Typing into a password field is refused by the accessibility service, and a
  sensitive screen blocks screenshots and all gestures regardless of which
  skill is running.

The gate is deliberately conservative. A false card is better than a message
or payment the user did not approve.

### Known limits (2026-12-09)

- Takeover detection uses practical signals only. Android does not report every
  touch while another app is in front, so a human touch that produces no
  accessibility event is not detected. A false pause is preferred.
- The screen is re-read after an approval only when the foreground app changed
  or the user paused the task; otherwise the approved action runs after a
  checkpoint. The accessibility layer still fails safely if a selector is gone.
- The notification fallback cannot edit text inline on every OEM. If the edit
  action is unavailable, Approve and Cancel still work. If notifications are
  blocked, the task stops rather than waiting forever.
- If the overlay card is registered but fails to appear (for example the system
  rejects the window), Jarvis posts the notification fallback once for that
  action. The next approval tries the overlay card again and falls back again
  if needed. If the notification cannot be posted either, the task stops and
  says so.
- A task now requires the overlay permission so the Stop button and border are
  always available. Without it, Jarvis refuses to start.
- History stores the goal, outcome, timestamps, and step count. Per-step text is
  deliberately not stored yet, so screen content cannot leak into the database.
  Screenshots are opt-in, stored once per completed task, and skipped on
  sensitive screens.
- Starting a second task while one is running returns "already working"; the
  replace/wait prompt from the spec is not built.
- Taps issued inside an allowed skill's own code (for example Spotify's
  fallback taps) are not label-classified. Sensitive-screen blocking still
  applies to them.

---

## 13. Out of scope for v1

- Root access.
- ADB, Shizuku, or a desktop helper.
- Lock-screen or screen-off control.
- Unattended tasks while the user is away.
- Two tasks running at once.
- iOS or desktop control.
- Automatic learning of new skills from demonstrations.
- Background screen capture when no task is running.

---

## 14. Future roadmap

- Optional Shizuku/ADB support for apps that block accessibility.
- On-device model fallback for simple commands and offline use.
- Learning routines from a user demonstration.
- Scheduled tasks and a task queue.
- Per-app skill packs with tested selectors.
- Richer vision for games and canvas-only apps.
- Instagram and other high-value app skills with stable selectors, classification, and verification.
- Scoped Notion MCP read/search first, followed by previewed writes and conflict resolution.
- A reusable workflow engine for inbox triage, follow-up drafting, and business operations.

---

## 15. Open questions

These were not decided in the first round and should be settled before or
during implementation:

- Exact border colours and animation style; reuse theme tokens where possible.
- Multi-task behaviour wording and UI (replace vs wait).
- How to handle incoming calls and high-priority notifications mid-task beyond
  the default "pause".
- Voice persona, language, and speaking speed.
- Whether trusted contacts or trusted apps ever get a faster approval path
  (current answer: no).
- Screenshot redaction details: crop margins, blur rules, and whether to blur
  avatars or notification previews.
- Tablet and foldable layouts for the border, cursor, and bubble.

---

## 16. Decision log

Recorded 2026-12-06 from the product Q&A.

| # | Question | Decision |
|---|---|---|
| Q1 | Control method | Standard Android permissions only; no root/ADB/Shizuku in v1 |
| Q2 | Autonomy | Full auto with approval gates and a visible Stop |
| Q3 | Observation | Accessibility tree first, screenshot fallback |
| Q4 | App scope | Generic loop plus existing per-app shortcuts |
| Q5 | Risky actions | All listed categories require one-time approval |
| Q6 | Screen feedback | Glowing border, cursor, Jarvis logo bubble |
| Q7 | Start/stop UX | Voice or chat start; floating orb with Pause/Stop/Resume |
| Q8 | Human takeover | Pause immediately; Resume continues from a fresh screen read; Stop available |
| Q9 | Failure | 2 retries per step; 15 steps or 2 minutes without progress, then hand back |
| Q10 | Privacy | Cloud AI allowed with sensitive-screen exclusions and local-only logs |
| Q11 | Voice | Speak only for questions, approvals, blockers, important messages, and user questions |
| Q12 | Approval UI | Floating card with Approve / Edit / Cancel; one-time only |
| Q13 | Takeover detection | Practical detection: human tap/scroll, app switch, Pause button, system interruption |
| Q14 | V1 proof | WhatsApp message, system setting change, Spotify playback |
| Q15 | History | Local-only, text steps, opt-in screenshots, 7-day retention, clear button |
