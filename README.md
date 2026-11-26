# Clearit: Phone Cleaner & Tools

An Android storage cleaner and file reader built with Kotlin and Jetpack Compose. Clearit finds duplicate and similar files, helps you review what to remove, and opens common file types in a built-in reader.

> **Status:** under active development (version 0.1.x).

## Features
**Clean up**
- **Storage overview** with real numbers from the system storage APIs and MediaStore
- **Exact duplicates** found in stages: file size, then a partial hash (first and last 64 KB), then a full SHA-256, with results cached in Room
- **Similar photos** grouped with a perceptual hash (dHash and Hamming distance), with a blur check that suggests keeping the sharpest photo
- **Same-name copies** such as `report (1).pdf`
- **Large file finder** with sorting and filters (videos, downloads, archives, APKs, old screenshots)
- **Duplicate contacts** finder and an **unused apps** list
- **Swipe review:** swipe photos to keep or delete, with undo and a review grid before anything is removed
- **Safe removal:** a confirmation sheet, then the system trash dialog on Android 11+, with each item verified as gone and an undo option. Permanent deletes are stated clearly.
- **Compression planner** that estimates the space you could save

**Reader**
- **PDF** with continuous scroll, zoom, page jump and thumbnails
- **Images** with pinch zoom and an EXIF panel
- **Video and audio** with Media3, background audio and resume position
- **Text and code** with lightweight syntax highlighting, search and large-file streaming
- **ZIP** browsing and extraction with protection against zip-slip and zip bombs
- **APK** details: package, version, SDK levels, permissions and signing-certificate hash (read-only, never installs)
- **Office, EPUB and HTML** viewers, with recents, favourites and bookmarks

## Design notes
- Permissions follow Android 8 to 15 rules, including partial photo access, with an in-app explanation before each system prompt.
- Files from other apps are only accepted as `content://` URIs, and parsing happens off the main thread with size limits enforced on the bytes actually read.
- Tool cards stay disabled until the feature behind them ships, and numbers are never invented.

## How it is built
- **Language and UI:** Kotlin, Jetpack Compose, Material 3, type-safe Navigation Compose
- **Architecture:** feature modules by package, with a `core`, `data` and `domain` split (use cases, models) and Hilt for dependency injection
- **Storage:** Room (hash cache) and DataStore
- **Media:** Media3
- **Size:** about 144 Kotlin source files with 15 test files

## Build it yourself
1. Open the folder in Android Studio (JDK 17).
2. Let Gradle sync, then run on a device or emulator with Android 8.0 (API 26) or newer.
3. Run the unit tests with `./gradlew testDebugUnitTest`.

## Author
**Prince Oppong**, software and web developer and tech educator.
[Portfolio](https://princeoppong.safeoddsfootballtips.com/) · [LinkedIn](https://www.linkedin.com/in/ohenebaoppong/)
