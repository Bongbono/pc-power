# PC Power

**Turn your PC on and off from your phone, at home or away. Simple, with no network setup.**

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="images/hero-dark.png">
  <img src="images/hero-light.png" alt="PC Power on Windows checking that the PC is ready, next to the Android app with its Turn on and Sleep buttons">
</picture>

## Why PC Power

1. **Simple comes first.** No IP addresses to type, no ports to open, no router settings. Install it, scan a QR code, and follow the steps on screen.
2. **Made for AI too (coming in v0.2.0).** You will be able to ask an AI assistant to turn your PC on or off through MCP, starting with Claude.

**You need a spare Android phone.** It stays at home on its charger and wakes your PC while you are out.

## Download

- **[Download Setup for Windows](https://github.com/Bongbono/pc-power/releases/download/v0.1.5/PcPower-Setup-v0.1.5.zip)** (recommended)<br>Adds PC Power to the Start menu. No administrator account needed to install.
- [Download Portable](https://github.com/Bongbono/pc-power/releases/download/v0.1.5/PcPower-Portable-v0.1.5.zip)<br>Unzip it and open `PcPower.exe`. Keep `portable.txt` next to it.

The Android app comes with it: just scan the QR code shown on your PC. Both the PC program and the app update themselves.

> [!NOTE]
> PC Power is an early version (v0.1.5) and is still being tested on real PCs and phones. The program is not code-signed yet, so Windows may show a warning when you open it.

## How it works

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="images/flow-dark.png">
  <img src="images/flow-light.png" alt="Your phone sends the request through Tailscale to the spare phone at home, which reaches your PC over the home network">
</picture>

A PC that is off cannot hear the internet. The spare phone is always on, so it passes your tap to the PC. You choose what turning off means: sleep, hibernate or shut down.

## What you need

- **A Windows PC** connected to your router with a network cable. Most PCs cannot be woken over Wi-Fi.
- **Your everyday phone**, Android 10 or later.
- **A spare phone**, Android 10 or later, kept at home on its charger. Without one, PC Power works only on your home Wi-Fi.
- **A Tailscale account** for use away from home. You log in once, on the spare phone. Tailscale is built into the app.

Some PCs also need one BIOS setting changed before they can be woken. PC Power shows you where to look.

## Get started

1. Unzip the download and open it on your PC. Press **Start**, and choose Yes if Windows asks for permission.
2. Scan the QR code with your spare phone, then log in to Tailscale on it.
3. Scan the next QR code with your everyday phone.
4. Run the wake test. Done!

## What's new in v0.1.5

- A step-by-step guide on first start. It also checks your internet, network cable and network card.
- Two versions to choose from: Setup (recommended) and Portable.

<details>
<summary>Earlier versions</summary>

**v0.1.4**
- The phone app updates by itself, without the PC.
- The PC and phones keep working together when their versions differ a little.

**v0.1.3**
- Updates are automatic and no longer need a key.
- The PC window only sets how the phone turns the PC off.
- Fixed the white scroll bar in the dark look.

**v0.1.2**
- Added automatic updates, a dark look and English.
- Turn on and turn off are now power buttons on the app's first screen.
- The app shows each step after you log in to Tailscale.

**v0.1.1**
- Connect several PCs and phones, and give them names.
- Added the wake test and a 10-second countdown you can cancel.

</details>

<sub>`PcPower.exe`, `PcPower.apk` and `update.txt` in this repository are used for automatic updates.</sub>
