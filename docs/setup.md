# Setup

## Build and install

The watch app needs the Pebble SDK (4.44), and the phone app needs JDK 21 and the Android SDK (36).

    cd watch && pebble build
    pebble install --phone <phone IP>      # needs the developer connection on in the Pebble app

    cd android && JAVA_HOME=$(/usr/libexec/java_home -v 21) ./gradlew installRelease

Install both together, since their messages have to match. The release build is signed with the local debug key, so an
update has to come from the same computer.

## Connecting Strava, Google Drive and sleep

All are optional. Set up the ones you want, then connect them under "Connections", at the bottom of Week.

**Sleep** comes from Health Connect and needs no setup here: turn on syncing with Health Connect in the Pebble app.

**Strava** needs a client ID and secret, and Strava only gives those to subscribers.

1. Create an app at [strava.com/settings/api](https://www.strava.com/settings/api), with `localhost` as the Authorization Callback Domain.
2. Put its keys in `android/local.properties`, which git ignores, and build again:

       strava.clientId=12345
       strava.clientSecret=...

The secret ends up inside the APK, so don't share a build that has one.

**Google Drive** needs no keys in the code. Google recognises the app by its package name and signature.

1. In the [Google Cloud console](https://console.cloud.google.com), create a project and enable the Google Drive API.
2. Set up the consent screen as External, with the scope `.../auth/drive.file`, and publish it. Left in testing, Google signs you out every 7 days.
3. Create an OAuth client of type Android, with package name `com.strengthlogger.app` and the SHA-1 from
   `keytool -list -v -keystore ~/.android/debug.keystore -storepass android`.

The console also wants links before it lets you publish. This repository works as the home page, [PRIVACY.md](../PRIVACY.md)
as the privacy policy, and `github.com` as the authorised domain. Leave the logo out, since adding one means a review.

What they do:

- A workout goes to Strava about two minutes after it is finished, so sets still on the watch can arrive first. Only workouts finished after connecting are sent. Older ones have "Send to Strava" in their menu.
- On Strava they are visible to followers only and muted, so they stay out of feeds. That needs the permission to read activities too. If your own default audience is Only You, they stay that way, as apps can't widen it. Later edits in the app are not sent.
- Your other activities of the last 90 days show up on Week, and today's on Today, when you open the app (at most every 15 minutes), when you pull that page or Today down, and once a day. What this app sent itself is left out.
  Strava lets apps keep its data for [seven days](https://www.strava.com/legal/api_policy), so they are read again each time, go after a week without a connection, and are not in the Drive backup.
- A workout with only climbs goes to Strava as rock climbing, with the grades in the description, and one with only yoga as yoga. One that has lifts too goes as weight training.
- Strava only takes exercises it has a name for, listed in `sync/StravaWorkout.kt`. Your own exercises go in the description.
- Your goals, what you typed in, how you slept and what you said is a commute are your own, so those are in the backup.
- The backup is one SQLite file, `Strength Logger/strength.db`, updated after changes. You can open it with DuckDB or Python.
- Connecting on a new phone offers to restore that file. Restoring only adds what is missing.
- Without a network, both wait and try again.

## Your own templates

Put them in `android/templates/templates.txt`, which git ignores, and they are on the phone after the next install:

    # Push day
    Bench Press: 45 x 10, 3 sets of 135 x 8, 140 x 6
    Push-Up: 2 sets of 15
    Sled Drag [Quads]: 90 x 20
    Bouldering: V2, 2 sets of V4
    Yoga: 30 min

- Use the names in `data/ExerciseLibrary.kt`. Any other name becomes an exercise of your own, filed under the muscle in brackets.
- Changes made on the phone win. A template is only updated from the file if you haven't edited it, and a deleted one stays deleted until its part of the file changes.
- "Share" under "Connections" gives you the phone's templates in the same format. They are also part of the Google Drive backup.
- `./gradlew testDebugUnitTest` checks the file. If the app can't read it, it says which line is wrong and loads none of it.
