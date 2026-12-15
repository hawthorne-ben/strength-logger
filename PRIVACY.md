# Privacy

Caliber is a personal, open source workout log. It has no server, no accounts, no ads and no analytics, and its
author never receives any of your data.

**On your phone.** Workouts, templates, your own exercises, goals and body weight are stored in the app's private storage. If Android's own
device backup is turned on, Android may include them in it. Sign-ins to Strava and Google are left out of that backup.

**Google Drive, only if you connect it.** The app asks for one permission, `drive.file`, which lets it see and change
only the files it created itself. It uses this to:

- save a copy of your workout database, which includes your body weight, to a "Strength Logger" folder in your own Drive
- read that copy back if you choose to restore it

Google user data is used for nothing else, and is not shared with anyone.

**Strava, only if you connect it.** Workouts you finish after connecting, and older ones you choose to send, are uploaded
to your own Strava account with their sets, times and weights. The app also reads your own activities of the last 90 days,
to show them next to your workouts. It keeps that copy on your phone only, reads it again daily, deletes it when it is 7 days old or
when you disconnect, and leaves it out of every backup. Nobody else gets to see it.

**Stopping.** Disconnect either service in the app at any time. To withdraw access fully, also remove the app in your
[Google account](https://myaccount.google.com/connections) or [Strava settings](https://www.strava.com/settings/apps).
Files in your Drive and activities on Strava stay until you delete them there. Uninstalling the app deletes what is on
the phone.

Questions: [open an issue](https://github.com/hawthorne-ben/strength-logger/issues).
