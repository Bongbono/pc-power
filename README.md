**English** | [한국어](README.ko.md)

# PC Power

**Turn your PC on and off from your phone, at home or away. Simple, with no network setup.**

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="images/hero-dark.png">
  <img src="images/hero-light.png" alt="PC Power on Windows checking that the PC is ready, next to the Android app with its Turn on and Sleep buttons">
</picture>

## Why PC Power

1. **Simple to set up.** You do not need to type IP addresses or change router settings. Install it, scan a QR code, and follow the steps on screen.
2. **Safer, because your PC is not left open to the internet.** You do not need to leave your front door open just to turn on your PC from outside. The phone at home turns it on from the inside, and it listens only to phones that you allowed.<br>And if someone still managed to control PC Power? They could turn your PC on and off, and change its nickname. PC Power has no feature for viewing your screen or files. That would be a very bored hacker.
3. **Works with AI, too (coming in v0.2.0).** You will be able to ask an AI assistant, starting with Claude, to turn your PC on or off. It connects through MCP.<br>For example, when there is work to do, the AI will be able to turn on your PC, do the work, and turn the PC off by itself when it is finished. PC Power handles turning the PC on and off.
4. **No more bending down. No more getting up.**
   - **Turning it on:** Is your PC under the desk, or on the other side of the room? Turn it on from your chair. The only problem: "The power button is too far away" is no longer a good excuse for not working.
   - **Turning it off:** You lie down for a short rest, and then you notice the noise of your PC. You are sleepy and already comfortable. Stay there, and turn it off from your bed or sofa.

**You need a spare Android phone.** Keep it at home on its charger. It turns on your PC when you are away.

## Download

- **[Download Setup for Windows](https://github.com/Bongbono/pc-power/releases/download/v0.1.6/PcPower-Setup-v0.1.6.zip)** (recommended)<br>Adds PC Power to the Start menu. No administrator account needed to install.
- [Download Portable](https://github.com/Bongbono/pc-power/releases/download/v0.1.6/PcPower-Portable-v0.1.6.zip)<br>Unzip it and open `PcPower.exe`. Keep `portable.txt` next to it.

To get the Android app, scan the QR code shown on your PC. Both the PC program and the app update themselves.

> [!NOTE]
> PC Power is an early version (v0.1.7) and is still being tested on real PCs and phones. The program is not code-signed yet, so Windows may show a warning when you open it.

## How it works

Turning on a PC from outside your home usually means opening a port on your router. That takes extra work, and it can be a security risk.

**PC Power works without opening a port.** A spare phone stays at home, already connected to your home network. When you tap **Turn on**, the spare phone receives your request and sends the turn-on signal to your PC from inside your home. That is why you need a spare phone.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="images/flow-dark.png">
  <img src="images/flow-light.png" alt="Your phone sends a request through Tailscale to the spare phone at home. The spare phone sends the turn-on signal to your PC inside your home network. No router ports are open.">
</picture>

- **Your router stays as it is.** There are no ports to open.
- **Your PC is not directly open to the internet.** Requests from outside go to the spare phone first.
- **Only your phones can control it.** The spare phone accepts requests only from phones that you allowed on your PC.

You can also turn the PC off the same way, and choose how: sleep, hibernate or shut down.

## What you need

### Just one spare Android phone.

Android 10 or later.

## Get started

1. Unzip the download and open it on your PC. Press **Start**, and choose Yes if Windows asks for permission.
2. Scan the QR code with your spare phone, then log in to Tailscale on it.
3. Scan the next QR code with your everyday phone.
4. Test turning on your PC from your phone. Then you are ready.

<details>
<summary>If your PC does not turn on</summary>

- Connect the PC to your router with a network cable. Most PCs cannot be turned on over Wi-Fi.
- Check the BIOS setting called Wake-on-LAN. It may be turned off. PC Power shows you which setting to change.
- Check that your PC supports Wake-on-LAN. Most desktop motherboards with a network port do. Some laptops, mini PCs and USB network adapters do not. Look for "Wake-on-LAN" or "WOL" in the product specifications or manual.

</details>

<details>
<summary>No spare phone yet?</summary>

You can still use PC Power on your home Wi-Fi. Add a spare phone later to use it away from home.

</details>

## What's new in v0.1.7

- After you install the phone app, just tap **Open**. It connects by itself, and you do not need to go back to the web page.
- When a new version is ready, "Check now" in Settings changes to "Update".
- If the QR code does not open, the program checks whether Windows is blocking your phone.
- New font: [Pretendard](https://github.com/orioncactus/pretendard) (SIL Open Font License).
- Tidier buttons, and every download now has the version in its name.

<details>
<summary>Earlier versions</summary>

**v0.1.6**
- The top of the window shows clearly that everything is working.
- You can remove the program and run "Test that it works" from Settings.
- Simpler words in the PC program and the phone app.


**v0.1.5**
- A step-by-step guide on first start.
- Two versions to choose from: Setup (recommended) and Portable.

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
