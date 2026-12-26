# PC Power

**Turn your PC on and off from your phone, at home or away. Simple, with no network setup.**

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="images/hero-dark.png">
  <img src="images/hero-light.png" alt="PC Power on Windows checking that the PC is ready, next to the Android app with its Turn on and Sleep buttons">
</picture>

## Why PC Power

1. **Easy to set up.** You do not need to type IP addresses, open ports or change router settings. Install it, scan a QR code, and follow the steps on screen.
2. **Works with AI, too (coming in v0.2.0).** You will be able to ask an AI assistant, starting with Claude, to turn your PC on or off. It connects through MCP.<br>For example, when there is work to do, the AI will be able to turn on your PC, do the work, and turn the PC off by itself when it is finished. PC Power handles turning the PC on and off. For the work itself, the AI uses other tools that you connect to it.

**You need a spare Android phone.** Keep it at home on its charger. It turns on your PC when you are away.

## Download

- **[Download Setup for Windows](https://github.com/Bongbono/pc-power/releases/download/v0.1.5/PcPower-Setup-v0.1.5.zip)** (recommended)<br>Adds PC Power to the Start menu. No administrator account needed to install.
- [Download Portable](https://github.com/Bongbono/pc-power/releases/download/v0.1.5/PcPower-Portable-v0.1.5.zip)<br>Unzip it and open `PcPower.exe`. Keep `portable.txt` next to it.

To get the Android app, scan the QR code shown on your PC. Both the PC program and the app update themselves.

> [!NOTE]
> PC Power is an early version (v0.1.5) and is still being tested on real PCs and phones. The program is not code-signed yet, so Windows may show a warning when you open it.

## How it works

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="images/flow-dark.png">
  <img src="images/flow-light.png" alt="Your phone sends the request through Tailscale to the spare phone at home, which reaches your PC over the home network">
</picture>

A PC that is turned off cannot receive requests from the internet. The spare phone at home stays on, receives your request and sends it to the PC. You can choose how the PC turns off: sleep, hibernate or shut down.

## What you need

- **A Windows PC** connected to your router with a network cable. Most PCs cannot be turned on over Wi-Fi.
- **Your everyday phone**, Android 10 or later.
- **A spare phone**, Android 10 or later, kept at home on its charger. Without one, PC Power works only on your home Wi-Fi.
- **A Tailscale account** for use away from home. You log in once, on the spare phone. Tailscale is built into the app.

Some PCs also need one BIOS setting changed before a phone can turn them on. PC Power shows you which setting to change.

## Get started

1. Unzip the download and open it on your PC. Press **Start**, and choose Yes if Windows asks for permission.
2. Scan the QR code with your spare phone, then log in to Tailscale on it.
3. Scan the next QR code with your everyday phone.
4. Test turning on your PC from your phone. Then you are ready.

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
- Fixed the white scroll bar in dark mode.

**v0.1.2**
- Added automatic updates, dark mode and English.
- Turn on and turn off are now power buttons on the app's first screen.
- The app shows each step after you log in to Tailscale.

**v0.1.1**
- Connect several PCs and phones, and give them names.
- Added a test for turning on the PC from a phone, and a 10-second countdown you can cancel.

</details>

<sub>`PcPower.exe`, `PcPower.apk` and `update.txt` in this repository are used for automatic updates.</sub>
