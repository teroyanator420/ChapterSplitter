# ChapterSplitter
ChapterSplitter is a utility for audiobooks that separates the chapters to smaller files for easier transcription, extracts the cover image, and allows changing formats.


REQUIRED SOFTWARE DEPENDENCIES
------------------------------------------------------------------------
[A] Java Development Kit (JDK) or Java Runtime Environment (JRE)
    - Required Version : Java 17 or higher
    - Verification     : Open terminal/command prompt and type:
                         java -version
    - Download         : https://adoptium.net/ or https://oracle.com/java/

[B] FFmpeg & FFprobe Multimedia Tools
    - Required Version : FFmpeg 4.4+ (FFmpeg & FFprobe binaries)
    - Verification     : Open terminal/command prompt and type:
                         ffmpeg -version
                         ffprobe -version

    - Windows Installation (via Winget):
      Open Command Prompt or PowerShell as Administrator and run:
      winget install Gyan.FFmpeg

    - macOS Installation (via Homebrew):
      brew install ffmpeg

    - Linux Installation (via APT / DNF):
      sudo apt update && sudo apt install ffmpeg   [Debian/Ubuntu]
      sudo dnf install ffmpeg                      [Fedora/RHEL]


3. ENVIRONMENT PATH CONFIGURATION
------------------------------------------------------------------------
Both `ffmpeg` and `ffprobe` executable binaries MUST be accessible from the
system PATH environment variable.

- On Windows:
  1. Press Win + R, type `sysdm.cpl`, press Enter.
  2. Go to the "Advanced" tab -> Click "Environment Variables".
  3. Under "System variables", select `Path` and click "Edit".
  4. Click "New" and paste the path to your FFmpeg `bin` directory
     (e.g., `C:\ffmpeg\bin`).
  5. Click OK on all windows and restart any open command prompts.
