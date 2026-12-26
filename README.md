# Andpeg

<img src="logo.png" width="96" alt="A clothes peg squeezing a video">

A no-frills video resizer for Android. Pick a video, trim it, choose a
resolution, optionally give it a maximum file size, and tap Resize. Underneath
it's the ordinary `ffmpeg` command-line program, with all its options hidden.

---

## Just want to try it?

Download **[Andpeg-1.0.apk](apk/Andpeg-1.0.apk)** to your phone and open it. No
building needed. Android will ask you to allow installs from your browser or file
manager first. It needs Android 10 or newer and a 64-bit ARM phone.

It's signed with a test key, so uninstall it before installing Andpeg from
anywhere else, including your own build.

---

## Building it

You need [Android Studio](https://developer.android.com/studio) and a phone
running Android 10 or newer with a 64-bit ARM processor (nearly all of them).
You don't need the NDK or CMake, as ffmpeg comes ready-built.

1. Clone this repository.
2. In Android Studio: **File → Open**, select the folder, and wait for the
   Gradle sync to finish. It will offer to install anything missing.
3. Plug in the phone (USB debugging on), pick it in the toolbar, and click the
   green **Run** ▶ button. An x86_64 emulator works too.

Or from a terminal:

```
./gradlew assembleGithubDebug        # app/build/outputs/apk/github/debug/
./gradlew testGithubDebugUnitTest    # the unit tests
```

For a version to share, use **Build → Generate Signed App Bundle or APK**.
Release builds are about half the size of debug ones, because only debug builds
include the emulator's copy of ffmpeg. Keep your signing key out of the
repository.

### The two versions

There are two versions of Andpeg, built from the same code:

* **github**: what you get here, and what Android Studio builds unless told
  otherwise. No ads, no ad code, no internet access.
* **play**: for the Play Store. The same app, with an ad banner once you
  start resizing, to help cover the cost of being there.

The only differences are in `app/src/github` and `app/src/play`. The play version
shows test ads unless there's an `admob.properties` file next to this README with
your own IDs in it (Git ignores that file):

```
appId=ca-app-pub-...~...
bannerId=ca-app-pub-.../...
```

Debug builds show test ads even then.

---

## What the options do

* **Start / end**: the slider trims the video. The pictures show the first and
  last frames of the clip.
* **Resolution**: the number is the video's *shorter* side, which is what 720p
  normally means: 1280 × 720 for a normal video, 720 × 1280 for one filmed
  upright. The other side is worked out to keep the shape. Videos are never
  enlarged.
* **Shrink the audio**: re-encodes to 32 kHz, 48 kbps, mono AAC. If it's not
  ticked, AAC sound is copied untouched. Anything else (e.g. Opus) is converted
  to 128 kbps AAC, as it might not play everywhere otherwise.
* **Maximum file size**: aims for 5% less than you type, with the audio
  counted in that. The result is also checked at the end; if it's still over,
  it's squeezed harder and redone, so nothing over the limit is ever saved. A
  size far bigger than the video needs won't pad it out.
  Left empty, it goes for good quality at whatever size that takes. Videos
  between 20 and 100 MB start with 20 MB filled in.

The output is H.264 in an MP4, saved to **Movies/Andpeg** as
`<original name>-AndpegResize.mp4`. If that name is taken, Android adds a number.

Resizing carries on if you leave the app or turn the screen off; there's a
progress notification.

HDR videos are converted to normal colours (otherwise they'd look washed out).
The original's hidden details, such as where it was filmed, are left out.

---

## How the code is laid out

```
app/src/main/
├── AndroidManifest.xml     permissions, the one screen, the one service
├── java/ie/andpeg/
│   ├── MainActivity.kt     the entire UI (Jetpack Compose)
│   ├── ResizePlan.kt       all the sums, and the ffmpeg command line
│   ├── VideoInfo.kt        what we know about the picked video
│   ├── Ffmpeg.kt           runs the ffmpeg and ffprobe programs
│   ├── ResizeService.kt    does the resize, saves it, shows notifications
│   ├── LicencesActivity.kt credits for everything Andpeg is made of
│   └── Links.kt            the small links at the bottom of the screen
├── assets/licences/        the licences' full text
├── jniLibs/arm64-v8a/      ffmpeg and ffprobe for phones
└── res/                    icon, theme, strings
app/src/github/             the GitHub version's donation link
app/src/play/               the Play Store version's ad banner
app/src/debug/jniLibs/      ffmpeg and ffprobe for the emulator
app/src/test/               checks for the sums; run on the PC
ffmpeg-build/               how the ffmpeg programs were made
store/                      the Play Store listing: text, pictures and answers
```

**`ResizePlan.kt` is the file to edit for most changes.** At the top are:

* `SAFETY_MARGIN`: the 5%.
* `RATE_TOLERANCE`: how strictly ffmpeg keeps to the size it's aiming for.
* `PRESET`: speed against quality. `veryfast` is quicker; `medium` looks a
  little better for the same size, but takes longer.
* `QUALITY_CRF`: the quality when there's no size limit. Lower is better and
  bigger.

Below them, `ffmpegArgs()` builds the command, using the same options you'd type
on a PC. The full command is printed to Logcat (tag `Andpeg`) on every resize.

After changing the sums, right-click `ResizePlanTest.kt` → **Run**.

## About the bundled ffmpeg

The library most apps used for this (ffmpeg-kit) has been discontinued, so
`ffmpeg-build/build-ffmpeg.sh` builds FFmpeg 9.0.3 from its official source. It
reads almost any format, but only writes H.264 + AAC in MP4. You only need the
script to update FFmpeg or change what's in it, and it needs Linux (or WSL). It
lists the exact versions of FFmpeg, x264 and dav1d used, and where they're from.

Two oddities, both explained in `Ffmpeg.kt`: the programs are named `lib*.so`
because Android won't run them otherwise, and the video is passed in as standard
input because Android's file picker gives out open files rather than paths.

## Troubleshooting

* **"Resizing failed"**: the red box shows ffmpeg's last error. Logcat (tag
  `Andpeg`) has the command and everything it said.
* **It's slow**: encoding uses the processor, not the phone's video chip, because
  the chip isn't reliable at hitting a file size. Set `PRESET` to `veryfast`, or
  pick a lower resolution.
* **It stopped after several hours**: Android 15 and newer only let an app do
  this in the background for about 6 hours a day. Opening the app resets that.

## Privacy

The version here has no ads, accounts or tracking, and doesn't ask for internet
access. Videos are processed on the phone.

The Play Store version shows an ad from Google AdMob, which uses the internet and
may collect data such as the phone's advertising ID. Where the law requires it,
it asks first. Your videos still never leave the phone.

The full details are in the [privacy policy](PRIVACY.md).

## Supporting it

Andpeg is free, and always will be here. If you'd like to say thanks, you can
[buy me a coffee on Ko-fi](https://ko-fi.com/muxa_play).

## Licence

Andpeg is free software under the [GNU General Public License](LICENSE),
version 3 or later. If you pass on the app, or a changed version of it, you must
make its source code available under the same terms.

It includes these programs, which have their own licences:

* [FFmpeg](https://ffmpeg.org): GPL version 2 or later, as built here. It includes
  parts of libjpeg, as changed by the FFmpeg developers: this software is based in part
  on the work of the Independent JPEG Group
* [x264](https://www.videolan.org/developers/x264.html): GPL version 2 or later
* [dav1d](https://code.videolan.org/videolan/dav1d): BSD 2-clause

The app's own Licences screen has the full list, with the text of each licence. The
Play Store version also includes Google's ad library, which isn't free software.
