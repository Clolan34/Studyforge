# ReadForge AI
**Listen. Understand. Master.** Installable Android 8+ reader with a Flutter interface and Kotlin document, SQLite, Keystore and audio components. Core reading, bookmarks, notes and Android narration require no account or internet.

| Edition | Features introduced |
|---|---|
| 1.0 | PDF/EPUB/TXT library, search, notes, bookmarks, progress, offline narration. |
| 2.0 | DOCX/PPTX, bounded on-device OCR, document chat, summaries and quizzes. |
| 3.0 | Optional Gemini Live, lecturer/podcast tools and configurable premium narration. |
| 4.0 | Offline spaced review, study timer, editable mind maps, goals and actual activity insights. |

All four have ascending Android version codes and the same package ID. A device can update from an earlier QA APK only if both are signed with the same certificate. Opening an APK from Files may require permitting that app to install it, then turning that permission off. Start with a text-based PDF or TXT file. Install an offline Android voice if none are available. Nothing requires an API key for core reading.

## Build
Flutter 3.29.3, JDK 21, Android SDK Platform 35 + Build Tools 35.0.0, and NDK 27.0.12077973. Configure ANDROID_HOME and the Flutter PATH. Run flutter pub get, flutter analyze --no-fatal-infos, and flutter test. Then run bash scripts/build-edition.sh 4, or pass 1, 2 or 3. Set READFORGE_INCLUDE_BUNDLE=1 for the unsigned Play preparation bundle. QA uses a local or CI-generated test key; no production signing credentials are included.
 
## More
[Features and known limitations](docs/FEATURES.md), [architecture](docs/ARCHITECTURE.md), [privacy and AI keys](docs/PRIVACY-AND-AI.md), [physical Android checklist](docs/DEVICE-TEST.md), and [milestone notes](docs/releases/).
