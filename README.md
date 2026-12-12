# NeatScan

A friendly, fully offline document scanner for Android (CamScanner-style).

## What it does
- **Camera with live page finder**: Document, Batch, ID card, Handwriting and Book modes, auto-capture, light Off / On / Auto, tap to focus, import from gallery or "Share to NeatScan".
- **Auto straighten**: finds the page edges (four independent edge maps scored by real edge support), corrects perspective with the true page aspect ratio, and lets you fine-tune corners with a magnifier.
- **Flatten curved / folded pages**: bowed edges are stretched back to straight lines; fold and crease shadows are lifted out by background normalisation.
- **Outside the page**: torn or folded corners and desk showing at the edges can be filled with *Smart texture* (inpainting plus the paper's own grain), *Paper colour*, *White* or a custom colour.
- **Turns pages the right way up** with ML Kit text recognition and levels tilted text.
- **Filters**: Auto, Magic colour, No shadow, Grayscale, B & W, Handwriting (ink boost), Lighten (ink saver), Photo. Adjust brightness, contrast, sharpness and clarity.
- **Handwriting tidy**: lines are levelled, aligned and evenly spaced by moving the original pen strokes, never redrawing them. Ruled lines can be removed.
- **Highlighter and pen** on any page.
- **ID card**: front and back placed at true size (85.6 x 54 mm) on one A4 page, rounded corners, ready to print like a photocopy.
- **Pages**: reorder by long-press drag, rotate, delete, add more, apply settings to all pages.
- **Export**: Original, Print (300 dpi, A4/Letter/Legal/A5 with safe margin) or Share (small file). Send to WhatsApp or Telegram directly, save to `Documents/NeatScan`, or save JPGs to `Pictures/NeatScan`.
- **AI scan** (optional): Google's on-device ML Kit Document Scanner from Play services.

## Build
GitHub Actions builds a signed release APK on every push (artifact `neatscan-apk`).
The `core` module is plain Kotlin + OpenCV and is unit-tested on the desktop JVM:
`./gradlew :core:test` writes sample images to `core/build/test-out/`.

Stack: Kotlin, Jetpack Compose (Material 3), CameraX, OpenCV 4.12, ML Kit text recognition, ML Kit Document Scanner.
