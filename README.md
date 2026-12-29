# jin — run a DeltaChat bot from your phone

jin turns an Android phone into a small bot host: it creates the bot's own
chatmail account, answers messages in the chats you invite it to, and
delivers webxdc apps (`.xdc` files) to those chats. Everything runs on the
phone as a foreground service; the only network traffic is IMAP/SMTP to the
public chatmail relay. No Google push, no third-party servers.

The bot's trust model is Delta Chat's own contact flow: whoever holds the
bot's invitation QR can reach it. Any accepted chat is served with its own
isolated list — a group gets a shared list, a direct chat gets a personal
list. There is no owner identity and no chat-side management; all management
is app-side.

Web page: <https://vanipy.com/jin/> explains jin, shows install steps and
links the APK. Updates are manual: install the latest APK over the existing
app; there is no in-app updater. It also has a separate throwaway **Jin demo (public)** contact
QR: there is **no automatic reply** (it is not scheduled; it reads mail only
while its owner starts a run), and it is **not private**.
Ordinary text is echoed back; list commands are available too. The free demo
runs on demand in GitHub Actions, not continuously and not on a schedule, and
does not host the full Android runtime. See [demo-bot/README.md](demo-bot/README.md) for caps,
cache-loss/schedule limits and recovery. Source: `web/`.

The roadmap is the [Roadmap](#roadmap): one line per item, each pointing at its issue.

## Using jin

1. **Create bot account** — one tap, one time. jin provisions ONE dedicated
   profile on the public chatmail relay via its dcaccount invite. This is the
   bot's own identity, never your personal account; the address is shown in
   the app.
2. **Start bot** — a permanent-notification foreground service
   (`specialUse` type, `START_STICKY`), same background model as the official
   DeltaChat-Android F-Droid flavor. Stopping the bot writes a STOP flag;
   the runtime closes its connection and exits (real stop, single-run lock).
3. **Show invitation QR** — the bot's SecureJoin setup-contact QR, generated
   on demand. Scan it from another device, or on the same phone tap
   "Open in DeltaChat", then send the bot any message. Add the bot to any
   chat: each group gets its own shared list and each direct chat its own
   personal list, kept separate. The QR text is a bearer invitation and is
   never logged.
4. **Publish new app version (.xdc)** — pick a `.xdc` file; the bot sends it
   to every chat it serves, with per-chat checkpoints and a correlated
   result. A chat that misses a publish is healed lazily on its next
   traffic — never deleting old instances, never downgrading a newer one.

**Diagnostics and logs** live in the left-edge menu: swipe from the left
edge of the screen, or long-press anywhere. The menu holds the log viewer
and the offline validation probe (no network).

## Trust and isolation

- Contact requests stay refused (the core's own boundary).
- Removal: when the core records the bot removed from a chat, access pauses;
  the list id, registrations and store file are kept, and re-adding resumes
  the same list (core chat ids are stable across remove/re-add). A revoked
  chat resumes only on grounded rejoin evidence — a late in-flight message
  alone never revokes the pause.
- Each served chat gets its OWN OpsStore (`ops-<id>.db`), its OWN stable
  list id and its OWN gate/bridge; histories never mix across chats.
- No chat-originated input can publish or administer: the per-chat gates are
  built with no owner address, so their DM command surface refuses everyone
  by construction.

## Purpose and the parked Bidik link

jin is the shared on-phone DeltaChat bot host that the owner's other apps
can talk through. The first planned user is bidik (capture requests in,
results out, both over DeltaChat, no phone number or login). That link is
parked: the Jin side route and transport provider exist, bidik does not use
them yet, and nothing is proven on a real phone. See
[docs/bidik-link.md](docs/bidik-link.md).

The public demo uses free on-demand GitHub Actions runs, not paid always-on
hosting and not a schedule.
The full hosted service remains a separate option, with no new hosting approved.
From-scratch redeploy, restart, state checks and teardown: [server/DEPLOY.md](server/DEPLOY.md).

## Related projects

- [tindak](https://github.com/irvan-putra/tindak) embeds this same bot
  runtime, alongside the todo lists it serves. jin is the
  standalone runner.

## Build

Host: JDK 17, Android SDK 34, gradle 8.7:

    gradle :app:assembleRelease

The APK is arm64-v8a only (the bundled Delta Chat core lib exists for no
other ABI). Native libs ship compressed (legacy packaging,
`extractNativeLibs=true`); zipalign before signing.

Local JVM tests (Robolectric, no device, no network/core):

    gradle -Pandroid.useAndroidX=true :app:testDebugUnitTest

They cover the publish IPC contract (immutable file, atomic request, DONE
dedup, pending REQ/PROG refusal, recreation reattach), the screen's state
machine and click wiring, and native-graphics renders of the three bot
states plus the diagnostics menu. The python wrapper suite
(`app/src/main/python/test_bot_runtime.py`) runs the trust/isolation model
against the shipped modules.

## Roadmap

Ideas and corrections, not built yet.

- **Group-chat witness (idea).** An independent bot that watches arriving and sent messages in a DeltaChat group to track false positives and false negatives in delivery, so reliability is measured rather than assumed. Private chats and credentials stay out of the public source. Nothing built. Tracked as issue #1.
- **Friendlier bot hosting (in progress).** Keep cleaning up onboarding and everyday controls so other people are comfortable running their own DeltaChat bot with jin; the first pass moved diagnostics into the hidden left menu and simplified the main buttons. Done means one person who is not Irvan, given the APK and nothing else, gets from a fresh install to a bot that serves one chat through the four steps in "Using jin" - create the bot account, start the bot, show the invitation QR and join from another device, publish a `.xdc` to that chat - without sending him a question, with every question they would have asked turned into a fix or a line in the guide, and the run written down in the repo. Tracked as issue #2.
- **Bot display name (correction).** Set the bot's real DeltaChat display name to "jin Irvan's bot", not only a local contact alias. Tracked as issue #3.
- **Decision model for message routing (idea).** A small typed-decision model (text plus a schema of questions, typed answers with probabilities, no written-out reasoning) could classify incoming DeltaChat messages and pick the bot or route, instead of hand-written rules. Engines: the hosted TypeSafe Jev API, or local open weights in the Bespoke Nimble class. See [Jev and its alternatives](https://vanipy.com/kaji/jev-alternatives/). Nothing built. Tracked as issue #4.
- **Visible, recoverable downloads (idea).** Download progress (bar, percentage, downloaded/total size, and an honest unknown-total state) for app downloads and list syncing, plus resumable downloads where safely possible, for slow internet. Nothing built. Tracked as issue #6.
- **Bot-running pill (idea).** The bot already runs as a foreground service with a permanent notification. On Android 16, promote it to a Live Update: the bot's state (serving N chats, or paused) as the status-bar chip, with one Stop action. It shows only while the bot is actually running and clears on a real stop. Below Android 16 it degrades to the normal ongoing notification. Background: [Continue Reading pill](https://vanipy.com/kaji/continue-reading-pill/). Nothing built. Tracked as issue #7.
- **A session that outlives the client (idea).** A terminal whose sessions live on a machine you own, survive a disconnect and continue on any device; see the [Rex note](https://vanipy.com/kaji/rex/), sent on 4 Dec 2026 with "Remind me to check this for Jin next week". For jin the property is the point: a restart or a dropped connection should resume the same conversations instead of re-reading history. Tracked as issue #9.
- **Who answers for what ships (idea).** The [software-factory note](https://vanipy.com/kaji/software-factory/) now carries the Codex Community Meetup livestream of 19 Dec 2026: the human keeps the spec and the review, and the person answers for what ships. jin is built by agents and shipped to other people's phones, so which checks it owns before asking anyone to trust a build is a real question. Tracked as issue #10.
- **The three questions before the bot answers for its host (idea).** A bot answering on someone else's phone needs all three of [Yoga's three questions](https://vanipy.com/kaji/ai-subset-software-engineering/): which messages it should answer at all, what reliable and controllable mean for a bot with no owner identity, and whether the host is better off. The contact-flow model answers the first only. Tracked as issue #15.

---

Built with AI assistance (Instinct and others). Not everything has been reviewed by Irvan.

- [#8 Android checks: all four coverage measures at 100%, gated so the scope can only grow](https://github.com/irvan-putra/jin/issues/8)
- [#11 Test the ops store's cloud path against a real libSQL endpoint](https://github.com/irvan-putra/jin/issues/11)
- [#12 Drive the site in a real browser before it deploys](https://github.com/irvan-putra/jin/issues/12)
- [#14 Mutation testing: mutmut, the gate and the first measurement](https://github.com/irvan-putra/jin/issues/14)
