# Dumb Scanner

Document scanner for Android. Put the sheet down, hold the phone over it, done: the app finds the document, takes the shot itself, straightens it, and turns it into a clean PDF.

No account, no cloud, no Google services – detection, rectification, filter and PDF output are written from scratch, and nothing leaves the phone.

**[Download the APK](https://github.com/eiseneuter/dumbscanner/releases/latest)** (Android 8 or newer)

| | |
|---|---|
| ![A test page shot at an angle, and the straightened result](screenshots/1.jpg) | ![Edit screen with the black-and-white slider](screenshots/2.jpg) |
| ![Dragging corners with the magnifier](screenshots/3.jpg) | ![PDF quality levels with close-up preview](screenshots/4.jpg) |

The screenshots use a generated test page.

## Features

- **Auto shutter:** finds the four edges of the sheet in the viewfinder and shoots as soon as the picture holds still.
- **Straight pages:** corrects perspective, recognises standard formats such as A4, Letter and ID card, and trims foreign borders – including the punched strip of sheet protectors. A4 always comes out at the same pixel size.
- **Black and white:** a continuous slider that acts instantly, from soft grey to hard black on pure white.
- **One edit screen for everything:** adjust corners and whole edges, rotate, zoom in – a magnifier shows what your finger hides.
- **PDF:** collect pages and save them one by one or together, under your own file name and in five quality levels with a close-up preview. Files go to `Download/DumbScanner`.
- German and English; light and dark mode follow the system.

## Build

Plain Java without layout XML (package `app.dumbscanner`), camera via CameraX.

`bauen.sh` builds `DumbScanner.apk` with the Android SDK, JDK and Gradle that ship with Unity's Android module; with a regular Android SDK, `gradle assembleRelease` does the same.

The image processing (`Kanten`, `Entzerren`, `Filter`, `PdfWriter`) is plain Java and can be tested on a PC with the programs in `test/`.

Code comments are in German.
