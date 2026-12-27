# Yuyu for Android

The native Android app for [Yuyu](https://github.com/twilighty-abhi/yuyu), the
free, self-hosted platform for community events. It covers the phone-first
jobs: signing in to your community's Yuyu server, your registrations and live
tickets (offline too) with your team, a personal agenda of starred sessions,
following organisers, and organiser day-of work: check-in at the door (with
adding walk-ins on servers that support it, and check-in lists, sessions and
rooms), guests and teams,
emails, the programme with speakers and live countdowns (saved for offline
use, for everyone on the organising team), live programme delays and closing
sign-ups, and scoring hackathon projects for judges; and notifications when the server sends them.

The app talks to the Yuyu mobile API (`/api/mobile/v1`). The contract lives in
[`docs/MOBILE_API.md`](docs/MOBILE_API.md) and
[`docs/mobile-api.openapi.yaml`](docs/mobile-api.openapi.yaml) (authoritative),
with sample responses in [`docs/mobile-api-fixtures/`](docs/mobile-api-fixtures).

## Requirements

- JDK 21 (the Gradle wrapper downloads Gradle 9.8.1)
- Android SDK with platform `android-37` (compile) and build-tools 36
- A `local.properties` with `sdk.dir=/path/to/Android/sdk` (not committed)

Targets Android 8.0 (API 26) and up; `targetSdk` 36.

## Build

```sh
./gradlew assembleDebug            # app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleRelease          # R8-minified release APK
./gradlew testDebugUnitTest        # JVM + Robolectric unit tests
./gradlew lintDebug                # Android lint (errors fail the build)
```

Release signing reads `YUYU_KEYSTORE_PATH`, `YUYU_KEYSTORE_PASSWORD`,
`YUYU_KEY_ALIAS` and `YUYU_KEY_PASSWORD` from the environment. Without them,
`assembleRelease` falls back to the debug key so it still builds locally; never
ship such a build.

App Links are verified for one web host, `events.makerfaire.in` by default. Build
for another host with `-Pyuyu.appLinkHost=events.example.org` (see
[Setting up a Yuyu server for the app](#setting-up-a-yuyu-server-for-the-app)).

## Notifications

The app **pulls** its notifications from the Yuyu server: there is no
Firebase Cloud Messaging or other push service, and nothing to set up
at build time. The server queues a message for each of the account's devices
(`me/push-devices`); an Android phone registers as a device without a token
and fetches its queue (provisional contract 1.11.0,
`GET me/push-devices/:deviceId/messages`, then
`POST me/push-devices/:deviceId/messages/ack`). On a Yuyu server, a super
admin turns on the Android app channel in the push notification settings;
servers without the messages route show "Not on this server yet" in Account →
Notifications.

- **Registering.** After every sign-in and on each start with a session, when
  the server has the route and its Android channel is on. The server binds the
  device to the app session and returns the same device when asked again.
- **Fetching.** About every minute while the app is in the foreground (and at
  once when it opens or comes back), and every 15 minutes in the background
  through WorkManager (only with a connection; Android may run it later while
  the phone is idle or the app is battery-restricted). Errors back off and the
  server's `Retry-After` is honoured. Nothing is fetched without a session.
- **Showing.** Each message becomes a local notification on its category's
  channel (`essential` interrupts), with the message's `tag` so a repeat
  replaces the earlier one. Delivery is at least once, so the ids already
  shown are remembered until they expire and never shown twice; expired
  messages aren't shown. Every fetched message is acknowledged, also when
  Android's notification permission is off, so the queue doesn't build up.
- **Tapping** opens the message's page in the app (tickets, event pages,
  feedback, Tickets, Account → Notifications) or in the browser, and only for
  the server it was fetched from while that server is signed in.
- **Signing out** or changing server cancels the background fetch and forgets
  the device (the server deletes it with the session). Android 13+ asks for the
  notification permission once, after the first registration.

## Connecting to a local Yuyu

Run the Yuyu web app on your computer (`npm run dev`, port 3000), start an
emulator and install a **debug** build. On the "Connect to your Yuyu" screen,
enter:

```
http://10.0.2.2:3000
```

`10.0.2.2` is the emulator's alias for your computer. Plain `http` is accepted
only in debug builds and only for `10.0.2.2`, `localhost` and `127.0.0.1`
(`app/src/debug/res/xml/network_security_config.xml`); release builds are
HTTPS-only. On a physical device, use `adb reverse tcp:3000 tcp:3000` and
`http://localhost:3000`.

Google sign-in appears only when the server's `GET /auth/config` reports it as
enabled with a web client id (see below).

## Setting up a Yuyu server for the app

There is nothing to configure in the app itself: each person types their
server's address (for example `events.example.org` or
`https://events.example.org`) on the "Connect to your Yuyu" screen and signs in.
The operator of the Yuyu server sets up the following.

- **HTTPS with a publicly trusted certificate.** Release builds accept only
  HTTPS and trust only the system CAs
  (`app/src/main/res/xml/network_security_config.xml`), so a self-signed or
  private-CA certificate fails with a network error.
- **`NEXT_PUBLIC_BASE_URL`** set to the same `https://` origin people type in
  the app. The server builds image, event, short-link and certificate URLs
  from it.
- **Google sign-in (optional).** It is offered in the app only when Google
  sign-in is configured on the server, in either place:
  - `AUTH_GOOGLE_ID` and `AUTH_GOOGLE_SECRET` in the server environment, or
  - the client ID and secret saved in **Super admin → Settings** (these win
    over the environment).

  The app asks Google for an ID token for that web client, so the same Google
  Cloud project also needs an **Android** OAuth client for package
  `com.twilighty.yuyu` with the SHA-1 fingerprint of the certificate that
  signed the installed APK. Optionally, set `GOOGLE_MOBILE_CLIENT_IDS` (a
  comma-separated list, environment only, with no Settings field) to that
  Android client ID: the server then accepts only tokens issued to the listed
  clients. If you set it, it must include the Android client ID, or every
  Google sign-in from the app fails.
- **App Links (optional).** So that links to the server open in the app, set
  `ANDROID_APP_SHA256_CERT_FINGERPRINTS` on the server to the SHA-256
  fingerprint of the app's signing certificate (`AA:BB:…` form,
  comma-separated for several; with Play App Signing, use Play's signing key).
  The server then lists it in `/.well-known/assetlinks.json`. The app must
  also be built for that host with `-Pyuyu.appLinkHost=events.example.org`;
  the default build claims only `events.makerfaire.in`. Without either, links
  open in the browser, and the app still works through the address typed in.

## Continuous integration and releases

`.github/workflows/android.yml` runs on every push to `main`, `feat/**` and
`fix/**`, on pull requests, and on `v*` tags. It runs the unit tests and lint,
then builds the debug APK, the release APK and the release bundle (AAB), and
uploads them as a `yuyu-<version>` artifact with a `SHA256SUMS.txt`, plus the
test and lint reports. It then checks that R8 kept everything the release APK
creates by reflection (`scripts/verify-release-apk.sh`) and, except for
releases, installs the release APK on an emulator and fails on any crash while
it opens deep links, rotates, recreates and restores the app
(`scripts/smoke-test.sh`; both scripts also run locally against any APK).

- **Newest build:** every push to `main` refreshes the `latest` pre-release on
  the [Releases page](https://github.com/twilighty-abhi/yuyu-android/releases).
- **Cut a release:** Actions → Android CI → Run workflow with a version, or
  `gh workflow run android.yml -f version=0.2.0`. It publishes `v0.2.0`.
- `versionCode` is the commit count, so published builds always increase.

See [`docs/RELEASING.md`](docs/RELEASING.md) for versioning, the signing
secrets (keep the keystore backed up and never change it) and installing on a
phone.

## Module map

| Module | What it holds |
|---|---|
| `:app` | `MainActivity` (splash, edge-to-edge, deep links), Hilt application, top-level navigation and bottom bar (Tickets, Organise, Account), notifications (`push/`: posting pulled messages, channels, notification taps, the foreground fetch loop) |
| `:core:common` | `AppResult`/`AppError`, dispatchers, `EventTimeFormatter` (event-timezone date styles), `AppearanceMode`, `AppBuildInfo` |
| `:core:designsystem` | `YuyuTheme`, colour/type/spacing/radius/elevation/motion tokens, event accent maths (`AccentMath`, `EventAccentScope`), brand (`DotMark`, `DotLockup`, `DotFace`, `DotLoader`), components, bundled fonts, debug gallery |
| `:core:network` | Retrofit APIs (`YuyuMobileApi`, `YuyuWebApi`, `StationApi`), DTOs for the whole contract, error envelope parsing, runtime base URL, bearer + refresh authenticator, SSE ticket client, station cookie-jar clients, Coil image loader, `ServerCapabilities` (which newer routes the server has) |
| `:core:database` | Room: cached own tickets, offline check-in roster, offline check-in queue (schemas exported to `core/database/schemas`) |
| `:core:data` | Repositories (Auth, Me, MyTeam, Agenda, Following, PublicEvents, OrganiserEvents, Guests, Teams, CheckIn, CheckInLists, WalkIn, Station, Broadcasts, DayOf, Judging, Push), the Keystore-encrypted session store, server store, preferences, offline check-in sync worker, notifications (`push/`: registration, fetch → show → acknowledge, the periodic fetch worker) |
| `:core:forms` | Registration questions as a Compose form (`DynamicForm`, all ten field types) with the server's validation and "show only if" rules (`FormLogic`), shared by registration, feedback and Add walk-in |
| `:feature:auth` | Server setup, sign-in (email/password, two-step code, Google), Account, Account → Notifications |
| `:feature:attendee` | My tickets, discover, event page, registration, live ticket with team, personal agenda, following organisations, feedback |
| `:feature:organiser` | Organisation events, event hub, guests, guest detail, teams on team events, day-of controls |
| `:feature:checkin` | Organiser scanner, Add walk-in, check-in lists and room mode, door-station PIN unlock, door station |
| `:feature:broadcasts` | Compose, preview and history of emails to guests |
| `:feature:judging` | Hackathon judge workspace: events you judge, projects to score, scoring with autosaved drafts |

Shared Gradle setup lives in `build-logic/` (convention plugins
`yuyu.android.application`, `yuyu.android.library`, `yuyu.android.compose`,
`yuyu.android.feature`, `yuyu.hilt`) and versions in
`gradle/libs.versions.toml`.

## Contributing / feature modules

- **Stay in your module.** Each feature exposes `NavGraphBuilder.xxxGraph(...)`
  and its `@Serializable` routes in `feature/<name>/.../navigation/`. Replace
  the placeholder `composable<…>` entries there; `:app` already wires every
  graph. Feature modules never depend on each other: to leave your feature, use
  a callback the graph function receives (e.g. `OrganiserExternalNavigation`),
  and add one in `:app` if you need a new exit.
- **Data comes from repositories** in `:core:data` (inject the interface into a
  `@HiltViewModel`). They return `AppResult<T>` with a typed `AppError`; show
  `error.message`, it is always UI-safe. Don't duplicate server rules beyond UI
  hints (`EventPermissions` only hides controls).
- **MVVM**: immutable `UiState` in a `StateFlow`, collected with
  `collectAsStateWithLifecycle()`. Keep text-field values in the composable or
  in snapshot state rather than round-tripping each keystroke through a flow.
- **Design system first.** Use `YuyuTheme.colors/typography`, the components in
  `core/designsystem/component`, `EventAccentScope(event.accentColor)` on
  event-facing screens only, and `EventTimeFormatter` with the event's
  timezone. Never hard-code hex values. Check light and dark in the debug
  gallery (Account → Design system).
- **Secrets**: never log or persist access/refresh tokens, ticket tokens or
  station PINs in clear. DTOs holding them override `toString()`.
- **Contract changes**: copy the new fixtures into
  `core/network/src/test/resources/fixtures/`; `FixtureContractTest` decodes
  every fixture strictly, so DTO drift fails the build.
- **Features newer than the server**: routes from contract 1.7.0 on (walk-ins,
  agenda, check-in lists and rooms, following, push devices, pulled
  notifications) answer 404 on older servers, the same body as an unknown id. Before showing such a
  feature, ask `ServerCapabilities.check(MobileFeature.…)` in `:core:network`
  and hide it unless the answer is `SUPPORTED`.
- Branch per feature (`feat/<name>`), merge back with `--no-ff`, and run the
  four Gradle commands above before merging.
