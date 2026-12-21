# ZetaFrame

A small, private Android app for sending photos, drawings, text and stickers to a
480×800 four-colour (black / white / red / yellow) Bluetooth e-ink photo frame.
By Cook Inventions.

No accounts, no analytics, no cloud. Pictures go from your phone straight to the
frame over Bluetooth and nowhere else.

The name comes from zeta potential, the particle charge that moves the pigments
in an e-ink panel.

> ZetaFrame is an independent project. It is not affiliated with, endorsed by, or
> supported by the manufacturer or seller of any frame. Use it at your own risk.

## Install

1. Download `ZetaFrame.apk` from the Releases page.
2. Open it on your phone and allow the install when Android asks.
3. Open ZetaFrame and tap **Add your frame**, then hold the back of the phone
   against the frame until it is found. Give it a name.

Needs Android 8 or newer, Bluetooth, and NFC for adding a frame (there is a
Bluetooth search fallback for phones without NFC).

## Use

- **Choose photo**, then **Send to frame**. A send takes about 9 seconds.
- **Edit photo**: reposition the photo, switch it to grayscale, draw, add text (8 fonts), add stickers.
- The frame has no blue or green ink, so photos heavy in those colours often look better in grayscale.
- **Preview** shows how the four inks will render the picture.
- Tap the frame name to switch between frames, add another, rename or remove one.

## Supported hardware

One model so far: the 480×800 black/white/red/yellow frame whose NFC tag reads
`<address>,6,480,800,BWRY,…`. It has been tested on a single unit. Other sizes or
colour sets are refused when you try to add them.

## How it talks to the frame

The frame exposes a Nordic UART Service (`6E400001-…`). Its NFC tag carries the
Bluetooth address and panel details; pictures travel over Bluetooth.

| Step | Bytes | Notes |
|------|-------|-------|
| Subscribe | `0100` to the TX CCCD | notifications on `6E400003` |
| Data message | `FF 01` + length (4, big-endian) + type + 96000 image bytes + checksum | length = whole message = 96008; type = device type from the tag |
| Commit | `FF 02 00 00 00 07 C4` | triggers the refresh |

Checksum = `((-Σ preceding bytes) & 0xFF) ^ 0x3C`. The data message is written to
`6E400002` in 180-byte write-without-response packets about 16 ms apart; faster
overflows the frame. Reply `FF 02 00 00 00 08 01 CB` = accepted, `… 08 00 CB` = rejected.

Image bytes: 2 bits per pixel (black 0, white 1, yellow 2, red 3), picture rotated
180°, sent column by column, four pixels per byte with the first in the high bits.

## Build

```bash
echo "sdk.dir=/path/to/android-sdk" > local.properties   # JDK 17, platform 34, build-tools 34.0.0
./gradlew :app:assembleDebug          # anyone
./gradlew :app:assembleRelease        # needs the signing key, see below
```

Release builds are signed with a private key that is **not** in this repository
(`zetaframe-release.jks` + `keystore.properties` in the project root). Android only
installs an update over an existing copy if it is signed with the same key.

## Code map

```
MainActivity.java   screens, edit tabs, frame list, NFC pairing, send flow
EditorView.java     the 480×800 document: photo, drawing layer, text and stickers
InkCodec.java       dithering to four inks and packing (pure Java, unit-testable)
ImagePipeline.java  Android wrapper around InkCodec
FrameProtocol.java  message framing, checksum, commit
FrameBle.java       connect, pace, confirm
FrameStore.java     saved frames
```

## Licence

MIT, see `LICENSE`. The bundled DejaVu Sans font is under its own free licence
(https://dejavu-fonts.github.io/License.html).
