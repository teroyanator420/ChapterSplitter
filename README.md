# ChapterSplitter v1.0

**ChapterSplitter** is a fast, multi-threaded desktop utility for audiobooks. It reads embedded chapter markers, splits long audiobooks into individual chapter files for easier listening or transcription, extracts embedded cover artwork, and converts audio formats—all in a portable, self-contained package.

---

## Key Features

* **Zero-Setup Portable Bundle:** Includes a bundled Java Runtime (JRE), `ffmpeg`, and `ffprobe` inside the release archive—**no external downloads, installations, or PATH configuration required**.
* **Fast Multi-Threaded Splitting:** Uses input-level seeking (`-ss`/`-to` before `-i`) across all available CPU cores to split multi-hour audiobooks in seconds without decoding prior audio.
* **Format Conversion & Bitrate Control:** Export chapters in **Original (Copy)** quality (lossless stream copy) or transcode to **M4A (AAC)**, **MP3**, **FLAC**, **OGG**, or **WAV** with selectable bitrates (`128k`–`320k`).
* **Selective & Editable Chapters:** Check or uncheck specific chapters to export, or double-click any chapter title in the table to rename it before splitting.
* **Batch Queue & Drag-and-Drop:** Drag and drop multiple audiobooks directly onto the window (or use **LOAD FILE** to select multiple files) and process your entire library with **SPLIT QUEUE**.
* **Cover Artwork Extraction:** Automatically extracts embedded `cover.jpg` during chapter export, or extract artwork standalone anytime using the **COVER** button.
* **Custom Borderless UI & Persistence:** Features Dark/Light themes, desktop edge-snapping, edge resizing, and automatic saving of your window position and preferences in `ChapterSplitter.ini`.

---

## Quick Start (End Users)

Because `ChapterSplitter` ships with its own Java runtime and FFmpeg binaries, getting started takes less than a minute:

1. **Extract the Archive:** Unzip `ChapterSplitter-v1.0-win64-full.zip` to any folder on your computer.
2. **Launch the App:** Open the extracted `ChapterSplitter` folder and double-click **`ChapterSplitter.exe`**.
3. **Load Audiobooks:** Click **LOAD FILE** or drag and drop one or more audiobooks (`.m4b`, `.m4a`, `.mp3`, etc.) anywhere onto the window.
4. **Configure Output:**
   * Choose your target **FMT** (format) and **RATE** (bitrate, enabled for M4A/MP3).
   * Check or uncheck individual chapters in the table, or use **ALL** / **NONE**.
   * *(Optional)* Change the **OUT** destination folder (defaults to `<audiobook_name>_chapters`).
5. **Export:** Click **SPLIT CHAPTERS** to process the active book, or **SPLIT QUEUE** to process every book in the batch sidebar.

### Keyboard Shortcuts
* **`I`** — Open the About & System Info dialog
* **`Esc`** — Confirm and exit the application

---

## What's Inside the Release Package

```text
ChapterSplitter/
├── ChapterSplitter.exe      # Standalone Windows launcher (uses bundled JRE)
├── app/                     # Compiled application JAR & runtime config
├── runtime/                 # Self-contained Java 17+ Runtime Environment
├── bin/
│   ├── ffmpeg.exe           # Bundled FFmpeg audio processor
│   ├── ffprobe.exe          # Bundled FFprobe chapter metadata reader
│   └── FFMPEG-LICENSE.txt   # FFmpeg license notice
├── README.md                # User manual and technical reference
├── REQUIREMENTS.txt         # System requirements & source build notes
└── LICENSE                  # GNU General Public License v3.0
```

*(Note: If you run the standalone `.jar` file manually outside of the release bundle, ensure Java 17+ and `ffmpeg`/`ffprobe` are installed on your system `PATH`.)*

---

## Building from Source (Developers)

If you modify `ChapterSplitter.java` and want to rebuild the `.jar` or standalone package:

1. **Prerequisites:** Java 17+ JDK (with `javac`, `jar`, and `jpackage`) and `ffmpeg`/`ffprobe` binaries.
2. **Compile & Create JAR:**
   ```cmd
   mkdir dist
   javac -d dist ChapterSplitter.java
   jar cfe dist\ChapterSplitter.jar ChapterSplitter -C dist .
   del dist\*.class
   ```
3. **Package Standalone Windows App:**
   ```cmd
   jpackage --input dist --name ChapterSplitter --main-jar ChapterSplitter.jar --main-class ChapterSplitter --app-version 1.0 --type app-image --dest release
   ```
4. **Bundle FFmpeg & Docs:** Copy `ffmpeg.exe`, `ffprobe.exe`, and `FFMPEG-LICENSE.txt` into `release\ChapterSplitter\bin\`, and copy `LICENSE`, `README.md`, and `REQUIREMENTS.txt` into `release\ChapterSplitter\`.

---

## License

`ChapterSplitter` is free, open-source software licensed under the **GNU General Public License v3.0 (GPLv3)**. See the included [`LICENSE`](LICENSE) file for full terms.

Third-party binaries (`ffmpeg` and `ffprobe`) are bundled unmodified in `bin/` under their respective open-source licenses (`bin/FFMPEG-LICENSE.txt`).
