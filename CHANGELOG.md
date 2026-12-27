# Changelog

All notable changes to Yuyu for Android. The app shows this file on the About
screen (Account → About Yuyu), so write entries for the people using the app.
Versions follow [semantic versioning](https://semver.org); releases are built
by GitHub Actions (see [docs/RELEASING.md](docs/RELEASING.md)).

## [0.2.0] - 2026-12-27

### Added
- Teams: on a team event, your ticket shows your team, whether you lead it, how full it is and who's in it (the leader marked), with a link to manage the team on the website. Your registrations show the team too.
- Personal agenda: when an event offers it, star sessions in the event's programme and see them under My agenda on your ticket and the event page, at their live times, soonest first, with clashes and delays marked. Your agenda opens offline too, and is removed from the phone when you sign out.
- Follow organisers: a Follow button next to the organiser's name on event pages, and Account → Following to see the organisations you follow and unfollow them. If your email address isn't verified yet, we email you a link to confirm first.
- Explore tab: discover and search public events, first in the bottom bar as on iOS.
- About screen with what's new, the people who build Yuyu, and the version.
- Schedule shows the hall each session is in and the event venue, with a map link.
- Events that are part of an event group (a conference or open day) send you to the group's page to register, or say when no registration is needed.
- Feedback links from your email open the form in the app, also without signing in (once you've chosen your server), and give you your certificate straight away.
- Check-in: event-group passes work with the offline guest list; a pass the saved list doesn't have asks for a connection instead of being turned away.
- Check-in: events with separate check-in for each day show which day a result is for, and the offline guest list lets people in again on the next day.
- Check-in: a note when a pass hasn't been through today's main entry (it never blocks entry).
- Check-in lists and sessions: choose a list ("Swag", "Lunch – Day 1") or a session instead of Entry, then scan, type a code or search by name. Each scan checks the guest in to the list straight away, with Undo, "Let in anyway" for the waitlist, the collected count, and the list's guests filtered by collected or not collected. Lists are set up on the website and need a connection.
- Room mode: set the phone to a room and every scan goes to the session open there, as the server sees it, with what's on now and next. Needs a Yuyu server with check-in lists.
- Organisers: on team events, Guests has a Teams view. Filter teams by status (with counts), search by team or member name, see each team's size, leader and who has checked in, and approve, decline or give a place to a whole team. Tap a member to open their details.
- Organisers: re-accept a declined guest from their details. The app says whether they got a place or joined the waitlist because the event is full.
- Guests show their team on team events. Team members are managed in Teams, since a team's place changes as a whole.
- Check-in: add walk-ins at the door. On events that take walk-ins, the check-in screen shows how many places are taken and an Add walk-in button: enter a name, an optional email (they're emailed their ticket) and the questions the organisers ask at the door, and the person is registered and checked in at once. When the event is full, people who manage registrations can still add someone over capacity after confirming; for an email that's already registered, the app offers to open that registration instead. Walk-ins need a connection and are never saved offline. Needs a Yuyu server with walk-ins.
- Hackathon judging: judges score projects on the phone. Open "Judge projects" from an event in Organise, or from Organise if you were invited only as a judge. Filter and search the projects, use "Score next project", open the code, demo and video links, give each criterion a score and add a private comment. Your scores save as you go, and you submit the review when every criterion is scored. While judging is open you can still change a submitted review with "Update review"; before judging opens and after it closes, scores are frozen.
- Notifications, when your Yuyu server sends them to the app: hear when your registration is approved, an event you're going to is cancelled or moved, a session you starred moves, its organisers send a message, an organisation you follow announces an event, or (for organisers) sign-ups are waiting. The app checks your server for new ones about every minute while it's open, and about every 15 minutes while it's closed (sometimes later when the phone is idle), so no Google services or other account are involved. Tapping one opens the ticket, event or page it's about.
- Account → Notifications: choose which kinds this phone gets, see your other browsers and phones and remove them, see why notifications can't arrive when they can't, and open Android's battery settings if they arrive late.

### Changed
- Links to events.makerfaire.in (tickets, event pages and feedback forms) open in the app.
- Certificates: when you type your email, a link to your certificate is emailed to your registration's address. When an event gives certificates only to guests who checked in, the app says so.
- Clearer messages when the server is busy or asks you to wait, including how long.
- The offline guest list keeps only fingerprints of tickets and passes on the phone, never the codes themselves.
- The offline guest list is deleted as soon as your session ends. Another account signing in on the phone never sees your guest list or sends your unsynced check-ins: they wait on the phone, shown to that person, until you sign in again, and are only removed if someone chooses to discard them.
- Guest lists saved by an earlier version are removed on update; download the guest list again before doors open.
- Offline check-ins sync in smaller batches; when the server is busy they wait on the phone and sync a minute later instead of showing an error. Nothing queued is ever dropped.
- Offline check-ins also sync in the background after the app was closed, and again when you sign back in.

### Fixed
- Sending an email to guests again after a failed or interrupted send no longer emails everyone twice.
- The app remembers each account that has signed in on this phone and, when the server supports it, uses that when you sign in with your password again, so this phone isn't locked out by other people's sign-in attempts on your account.
- When your session ends without you signing out (a password change, "Sign out everywhere", 180 days after signing in, or a lost connection while it was being renewed), the app signs you out once, says why, and removes that account's saved tickets, reminders and drafts.
- After too many sign-in attempts or wrong codes, the app shows how long to wait and lets you try again only then.

## [0.1.0] - 2026-10-27

The first release.

### Added
- Connect to your community's Yuyu server and sign in with email and password, a two-step code, or Google.
- Tickets: your registrations, a live ticket that updates when you're checked in, and tickets that open offline at the door.
- Event pages with registration forms, the programme and speakers; feedback forms and certificates.
- Event reminders before your events start.
- Organisers: an event hub with live counts, guests to search, approve, decline and add, and emails to guests.
- Check-in: scan tickets, type a code or search by name; fast mode; an offline guest list that syncs later; door stations unlocked with a PIN.
- Schedule for everyone on the organising team, saved for offline use, with speakers, a live countdown for each session, and what's on now and next.
- Day-of controls: running-late delays, opening and closing feedback, and closing sign-ups.

### Fixed
- Opening the camera to check guests in no longer closes the app.
- The app recovers instead of closing when the phone's secure storage or settings files are damaged.
