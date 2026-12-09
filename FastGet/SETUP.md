# FastGet – IDM-style downloader for Android

1. Android Studio -> New Project -> "Empty Activity" (Compose), package `com.example.fastget`, min SDK 24.
2. Copy the 2 Kotlin files over `app/src/main/java/com/example/fastget/`.
3. Merge `AndroidManifest.xml` entries and `gradle_additions.txt` into your project.
4. Sync, run on a real device (yt-dlp needs a device/ARM emulator).

How it works
- Direct file links (.mp4, .mkv, .zip ...): split into 8 parts, downloaded in parallel with HTTP Range requests (this is the IDM speed trick).
- Page links (YouTube, Twitter/X, Facebook, Instagram, 1000+ sites): handled by yt-dlp, with parallel fragment downloads.

Files are saved to: Android/data/com.example.fastget/files/Download
