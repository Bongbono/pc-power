# PC Power

Turn your PC on and off from your phone, even when you are away from home. PC Power updates itself from this repository.

## Download

Get the latest version from [Releases](https://github.com/Bongbono/pc-power/releases).

- **Setup (recommended)**: `PcPower-Setup`. Installs without administrator rights, appears in the Start menu, and can be removed in Windows Settings.
- **Portable**: `PcPower-Portable`. Unzip it anywhere and open `PcPower.exe`. Keep `portable.txt` next to it.

Both versions update themselves and share the same settings, so you can switch at any time. Get the phone app by scanning the QR code in the program.

## Files for automatic updates

- `PcPower.exe`: the latest Windows program, with the Android app inside. Opening it on its own installs PC Power.
- `PcPower.apk`: the latest Android app
- `update.txt`: the version and its signature. If it is changed, the update is rejected.

# What's new

## v0.1.5 (2026-12-26)

### New
- A step-by-step guide on first start, from hello to all set. It also checks your internet, network cable and network card.
- Two versions to choose from: Setup (recommended) and Portable.

## v0.1.4 (2026-12-26)

### New
- The phone app now updates by itself, without the PC. It downloads on Wi-Fi, or you can check now in Settings.

### Changed
- Checking for updates is more reliable.
- The PC and phones keep working together when their versions differ a little.

## v0.1.3 (2026-12-26)

### Changed
- The PC window no longer has turn off and restart buttons. It only sets how the phone turns the PC off.
- Updates are automatic and no longer need a key. See the status in Settings.

### Fixed
- The scroll bar is no longer white in the dark look.

## v0.1.2 (2026-12-26)

### New
- The PC program updates itself when a new version is out. The phone app gets updates from the PC on your home Wi-Fi.
- Choose a dark look and English. By default, both follow your device.
- The version is shown next to the name.

### Changed
- Turn on and turn off are now power buttons on the app's first screen.
- After you log in to Tailscale, the app shows each step and how long to wait.

## v0.1.1 (test 2, 2026-12-26)

### New
- Connect more than one PC and more than one everyday phone.
- Name your PCs, phones and places.
- Check and test whether your phone can wake the PC.
- The PC counts down 10 seconds before turning off, and you can cancel it there.
- Starts with Windows, and the app can be installed without a camera.

### Fixed
- You can start the home phone again after pausing it.
- Text is no longer cut off at larger display scales.
