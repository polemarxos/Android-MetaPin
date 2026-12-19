<p align="center"><img src="docs/icon.png" width="128" alt="MetaPin icon"></p>

# MetaPin

Read and edit the metadata of your photos and videos on Android, with the focus on **location**. Put a photo on the map, copy the place from another photo, or geotag a whole trip from a GPX track.

<p align="center">
  <img src="store/screenshots/1.png" width="240">
  <img src="store/screenshots/2.png" width="240">
  <img src="store/screenshots/3.png" width="240">
</p>

## Features
- **Location on a map**: move the map under the pin, long-press, or search a place (street, satellite and terrain maps)
- **Paste anything**: decimal coordinates, degrees-minutes-seconds, Google Maps, OpenStreetMap and Apple Maps links (short links too)
- **Copy from another photo**, or copy and paste a location between files
- **Many files at once**: select in the gallery and set location, date or info for all of them
- **GPX geotagging**: photos get the place where your track was when they were taken (camera time zone and clock correction)
- **Altitude** (typed or looked up) and **camera direction**
- **Dates**: set the date taken, or shift every date when the camera clock was wrong
- **Info**: author, copyright, description, camera make and model
- **Privacy**: remove the location or all metadata, or **share a clean copy** and keep the original
- **All tags** of a file, searchable, export to text or JSON
- **Photo map** of everything with a location
- **Change the original or save a copy**, with **backups and undo** in History
- Opens from the gallery's **Share** and **Open with**; share a place from Google Maps to MetaPin to copy it
- Greek and English, light / dark theme, Material You colours
- Updates itself from GitHub Releases

## Formats
| | Edit | Read |
|---|---|---|
| Photos | JPEG, PNG, WebP, HEIC/HEIF, AVIF, DNG, TIFF | + RAW (CR2, CR3, NEF, ARW, ORF, RW2…), GIF, BMP, PSD |
| Videos | MP4, MOV, 3GP | + MKV/WebM, AVI |

How the edits are made:
- Only the metadata changes; the picture and video data stay byte-for-byte the same.
- Camera maker notes keep working: changed EXIF parts are written next to the old ones, not moved.
- Removed data is overwritten with zeros, not just unlinked. That includes the copy of the location in XMP, and the location inside motion-photo videos.
- Videos keep the location where Android and Google Photos (`©xyz`) and Apple (QuickTime keys) look for it.

## Setup
Allow access to **photos and videos** (and their locations) when asked. On Android 12+, **Settings → Access → Media management** lets MetaPin save without Android asking each time.

## Download
Get `MetaPin.apk` from [Releases](https://github.com/polemarxos/Android-MetaPin/releases). Needs Android 11 or newer.

## Build
```
./gradlew testDebugUnitTest assembleRelease
./gradlew testDebugUnitTest -Pscreenshots --tests LayoutCheck        # GUI check → app/build/layout
./gradlew testDebugUnitTest -Pscreenshots --tests StoreScreenshots   # store/screenshots/1-3.png
SAMPLES_DIR=/path/to/camera-files ./gradlew testDebugUnitTest --tests '*SamplesExport'
python3 tools/check_samples.py /path/to/camera-files app/build/samples-out   # checks every edit with exiftool, Pillow and ffmpeg
```
Kotlin + Jetpack Compose, minSdk 30. The metadata engine (`core/`) is plain Kotlin and runs in JVM tests. Maps by osmdroid (OpenStreetMap, OpenTopoMap, Esri), place search by Nominatim, altitude by Open-Meteo, tag reading by metadata-extractor.
