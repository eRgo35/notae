# Notæ privacy policy

Effective date: 30 November 2026

This is the privacy policy of Notæ, a score library app for Android developed by Michał Czyż as an open-source project (<https://github.com/eRgo35/notae>).

## Summary

Notæ does not collect, send or sell any personal data. It has no accounts, no ads, no analytics and no crash reporting. It connects to the internet only to download your library from a link you typed and, if you turn on sync, to the sync server you typed. Both are off until you set them up. Everything Notæ stores stays on your device, under your control, unless you turn on sync, and then it goes, encrypted, only to that server. No data reaches the developer.

## Permissions

Notæ asks you to approve one permission, the camera, and only when you tap **Scan QR code** to join sync. It has no storage, microphone, location or contacts access. The camera frames are read on the device to find a QR code; they are never saved or sent anywhere. If you refuse, you can type the sync code instead. It has the internet permission, used only for the library link and for sync below, and the network state permission, used only to check for updates on Wi-Fi (or another unmetered network) and not on mobile data. The only other permission is an internal one, added by Android's support libraries, that keeps the app's own messages private to the app.

## Your PDF folder

You choose your folder of PDF scores with Android's folder picker. It can be on internal storage, an SD card or any other location the picker offers. Android gives Notæ **read-only** access to that folder only. Notæ reads the PDFs to build its index, but never changes, moves, renames or deletes them, and never writes into the folder. The only exception is if you pick that folder as the place to save an **Export sets** file.

If you choose a folder from a cloud storage app, that app, not Notæ, may download the files when Notæ reads them.

## A ZIP of scores

Instead of a folder, you can import a ZIP file of PDF scores: one you pick in Android's file picker, or one you share to or open with Notæ. Notæ reads only that file. It unpacks the PDFs in it (and a `.notae/` folder from the Notæ PC tool) into its private app storage, which then is your library; other files in the ZIP are skipped, and the ZIP itself is not changed. Importing another ZIP replaces those PDFs. Choosing a folder instead deletes Notæ's copy; your ZIP file stays where it is.

**From a link** downloads the ZIP from the address you type (HTTPS only). With **Keep up to date** on, Notæ keeps that address and, when you open the app on Wi-Fi or another unmetered network (at most once an hour) or tap **Check for updates** in Settings › Library, asks the server whether the ZIP changed and downloads it if it did. Each request contains only the address, the app's name and version (`Notae/0.13.0`, not your device model), a fixed app key that is the same in every copy of Notæ (it identifies the app, not you; it goes only to the Notæ library servers `files.c2yz.com` and `czyz.icu`), and the version markers the server sent last time; the server also sees your IP address, as with any download. Notæ sends no identifier, account or usage data. The server that hosts the link, and any server it redirects to (chosen by whoever gave you the link, not by Notæ), may log these requests under its own policy. **Stop updating** in Settings › Library forgets the address. If a link leads to a web page rather than a ZIP, Notæ offers to open it in your browser.

## Sync

Sync is off until you turn it on in Settings. Notæ has no default server: you type the address of a sync server, and Notæ sends sync requests only there, and none while sync is off. The server may be your own or one someone gives you. Notæ has no accounts. You create a chain on one device, which shows a 24-word sync code (and a QR code), and join other devices by typing, pasting or scanning it.

The code never leaves your devices. Notæ derives from it a chain id, a bearer token and the encryption keys. Records are encrypted on the device (XChaCha20-Poly1305) before they are sent. What the server receives:

- the chain id and the bearer token;
- for each record, an id (a keyed hash, not your score's name) and an encrypted blob, with its size and the times it was written and read;
- your IP address, as with any request.

The server's operator cannot read your records. They can see how many there are, how large and when they change. Your PDFs, the library index and thumbnails are never synced. You choose what syncs: favorites, sets (with set notes), score notes, drawings, recent scores and some settings. The choice stays on the device. Anyone who has your sync code can read and change the synced records, so keep it private. If you lose every device and the code, the synced copy cannot be recovered.

**Turn off sync** forgets the code on this device, keeps all its data and stops all sync requests. The chain stays on the server and other devices keep syncing. **Delete data on the server** removes the chain and its records for every device. The server then refuses that chain for good, and the devices turn sync off and keep their data. The server may keep its own backups and logs under its operator's policy.

The code is kept in Android's private storage, encrypted with a key held in the Android Keystore. Anyone who has your device unlocked, or root access to it, can read it. The web app, which does not have sync yet, will keep it in the browser's IndexedDB, where script from the same site can read it.

## Data stored on your device

Notæ keeps the following in its private app storage, which other apps cannot read:

- **the folder you chose:** its name and Android's read-only access to it; or **the PDFs of a ZIP you imported** and its name;
- **an index of your scores:** file paths and names, sizes and dates, a fingerprint (SHA-256) of each file, numbers, titles, composers and tags, including your edits to them (Notæ never writes these edits into the PDFs), and the text already embedded in the PDFs (on Android 15 and later);
- **a thumbnail** of each score's first page;
- **your favorites, recently opened scores, sets** (with their descriptions, text items and set notes) **and score notes**;
- **a shared set you received**, until you accept or decline it;
- **your settings:** display preferences, language, and the section and score last shown;
- **if you use sync:** the server address, the sync code (encrypted with an Android Keystore key), the sync choices, and a record of what was synced.

Notæ updates this data when you scan your folder, edit something, or open a score.

## Retention and deletion

This data stays on your device until you delete it. Clear Notæ's storage in Android's settings, or uninstall the app, and all of it is removed, Notæ's copy of an imported ZIP's PDFs included. Your PDF folder and your ZIP files are not affected. The developer has no copy of your data, so there is nothing the developer could access, correct or delete on your behalf. Files you exported or shared, and Android backups, are not removed by uninstalling Notæ.

## Android backup

Notæ uses Android's standard app backup. If backup is turned on for your device (for example Google One backup), Android may include Notæ's app data in it, and in a transfer to a new device. This is done by Android under your Google account's settings, not by Notæ, and you can turn it off in Android's backup settings. After a restore, you choose your PDF folder again.

## When you hand something to another app

Data leaves Notæ only when you act. The app that receives it then handles it under its own privacy policy.

- **Opening a score** in the system's PDF app (a setting) gives that app temporary read-only access to that one PDF: Samsung Notes if it is installed, otherwise the app you pick in Android's chooser. That app may keep its own copy.
- **Voice search** opens your device's speech recognition app. Notæ does not record audio. The speech app may process your voice, possibly online, and gives Notæ only the recognised text.
- **Sharing a set** sends a `.notae-set` file and a plain-text list through Android's share sheet to the app you pick. The file contains the set's name, date, description, internal id and last-change time, its text items, and for each score its number, title, composer, path in your library and fingerprint. With **Share set with notes** it also contains your set notes, which then also appear in the text list. It never contains your PDFs, score notes or favorites.
- **Export sets** (in the library's menu) or **Export sets and favorites** (in Settings › Backup) saves a file to a location you pick. It contains all your sets (with set notes), favorites and score notes, including each score's library path and fingerprint. It does not contain your PDFs, index, thumbnails, recent scores or settings.
- **Importing** a shared set or a backup, from Settings › Backup, "Open with" or "Share to Notæ", reads only that one file and saves its sets, favorites and notes in Notæ's app storage.

## Security

Notæ's data is protected by Android's app sandbox: other apps cannot read it. Notæ sends your data nowhere except, if you turn on sync, encrypted to the server you typed (its only other network use is downloading the library link), and it offers other apps only the files you hand them: a set you share, or a score you open in another app.

## Google Play

If you install Notæ from Google Play, Google's privacy policy applies to the download. The developer sees only the anonymous, aggregated statistics that Google Play Console provides.

## Children

Notæ is not directed at children and collects no data from anyone.

## Changes

Changes to this policy are published in this file with a new effective date. The full history is in the project's Git repository.

## Contact

Questions about this policy: email <mike@c2yz.com>, or open an issue at <https://github.com/eRgo35/notae/issues> (issues are public).
