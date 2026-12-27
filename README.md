**English** | [한국어](README.ko.md)

# WakeRidge

**Turn your PC on and off from your phone, at home or away. Simple, with no network setup.**

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="images/hero-dark.png">
  <img src="images/hero-light.png" alt="WakeRidge on Windows with a list of other PCs at home and at the office, next to the Android app, where you tap the moon to turn on a PC">
</picture>

## Why WakeRidge

1. **Simple to set up.** You do not need to type IP addresses or change router settings. Install it, scan a QR code, and follow the steps on screen.
2. **Safer, because your PC is not left open to the internet.** You do not need to leave your front door open just to turn on your PC from outside. The phone at home turns it on from the inside, and it listens only to those you allowed.<br>And if someone still managed to control WakeRidge? They could turn your PC on and off, restart it, and change its name. WakeRidge has no feature for viewing your screen or files. That would be a very bored hacker.
3. **One phone for all your PCs.** The living room PC, the studio PC and the office PC are all in one app, grouped by place. You do not need a separate app for each PC.
4. **Many phones for one place.** Connect the phones of your family or coworkers, and any of them can turn the PC on and off. No more calls asking, "I'm out, can you turn on my PC?"
5. **Just ask your AI.** Say "Turn on my PC" to an AI assistant such as Claude, and it does. [See how it works](#turn-your-pc-on-by-asking-an-ai).
6. **No more bending down. No more getting up.**
   - **Turning it on:** Is your PC under the desk, or on the other side of the room? Turn it on from your chair. The only problem: "The power button is too far away" is no longer a good excuse for not working.
   - **Turning it off:** You lie down for a short rest, and then you notice the noise of your PC. You are sleepy and already comfortable. Stay there, and turn it off from your bed or sofa.

**What you need:** one spare Android phone (Android 10 or later). Keep it at home on its charger. It turns on your PC when you are away.

## Turn your PC on by asking an AI

Connect an AI assistant such as Claude, and turn your PC on and off by chatting.

- **"Is my PC on?"** The AI tells you whether your connected PCs are on.
- **"Turn on the living room PC."** The AI turns it on through your home phone.
- **"Turn off the office PC."** It also works for PCs in other places.

When there is work to do, the AI can also turn on your PC, do the work, and turn the PC off by itself when it is finished. WakeRidge handles turning the PC on and off.

**Only an AI that you allowed can use it.** It connects through MCP, and the connection is complete only after you press Allow on your phone. Through WakeRidge, the AI can only check whether a PC is on, turn it on, and turn it off.

<details>
<summary>To connect an AI</summary>

1. In the app or the PC window, press **+ Connect AI** and choose the AI you use. It shows the steps in order.
2. Follow the steps to copy the address and paste it into the AI's settings.
3. Type the two-digit number from the AI's page into WakeRidge on your phone, then press **Allow**.
4. Ask the AI, "Is my PC on?"

You connect an AI only once. It can also use PCs that you add later and PCs in other places. You can disconnect it at any time, from your phone or your PC.

</details>

## No need to open the app

Tap the widget on your home screen once. The moon goes down, the sun comes up, and your PC is on. When you turn it off, the sun goes down and the moon comes back.

<picture>
  <source media="(prefers-reduced-motion: reduce)" srcset="images/widgets-still.png">
  <img src="images/widgets.webp" width="484" alt="After a tap on the widget, the moon goes down behind the ridge, the sun comes up and the PC turns on. After another tap, the widget counts down, the sun goes down and the moon comes back. The large widget shows every PC, one per row.">
</picture>

Choose a widget for one PC, or the large widget that shows every PC, one per row. The moon and the sun move on Android 12 or later.

## More things it can do

- **Turn on one PC from another PC.** PCs connected to the same phone appear in each other's window by themselves. You can block this in Settings.
- **Choose how to turn off.** Sleep, hibernate or shut down. You can also restart the PC from your phone.
- **Disconnect a lost phone.** Remove it from all your PCs at once.
- **Look after the home phone.** When its battery is low, your PC and your phone tell you.

## Download

- **[Download Setup for Windows](https://github.com/Bongbono/wakeridge/releases/download/v1.0.1/WakeRidge-Setup-v1.0.1.exe)** (recommended)<br>Adds WakeRidge to the Start menu. No administrator account needed to install.
- [Download Portable](https://github.com/Bongbono/wakeridge/releases/download/v1.0.1/WakeRidge-Portable-v1.0.1.zip)<br>Unzip it and open `WakeRidge.exe`. Keep `portable.txt` next to it.
- [Download the Android app](https://github.com/Bongbono/wakeridge/releases/download/v1.0.1/WakeRidge-v1.0.1.apk)<br>You can start with the app. It shows you how to install WakeRidge on your PC and connect to it.

Both the PC program and the app update themselves.

> [!NOTE]
> The program is not code-signed yet, so Windows may show a warning when you open it. See [If something does not work](#if-something-does-not-work) for how to open it.

## What's new in v1.0.1

- Setup now shows that it is installing, and WakeRidge no longer opens behind other windows afterwards.
- The keys that connect your phones are locked on the PC. A copied settings file does not work on another PC.
- On your home network, on, off and status messages between the PC and your phones are now encrypted.

## How it works

Turning on a PC from outside your home usually means opening a port on your router. That takes extra work, and it can be a security risk.

**WakeRidge works without opening a port.** A spare phone stays at home, already connected to your home network. When you tap **Turn on**, the spare phone receives your request and sends the turn-on signal to your PC from inside your home. That is why you need a spare phone.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="images/flow-dark.png">
  <img src="images/flow-light.png" alt="Your phone sends a request through Tailscale to the spare phone at home. The spare phone sends the turn-on signal to your PC inside your home network. No router ports are open.">
</picture>

- **Your router stays as it is.** There are no ports to open.
- **Your PC is not directly open to the internet.** Requests from outside go to the spare phone first.
- **Only those you allowed can control it.** The spare phone accepts requests only from the phones and PCs that you connected, and from an AI that you allowed.

Turning off works the same way. To control PCs in another place, such as your office or your parents' home, keep one spare phone there too.

## Get started

1. Open the downloaded file on your PC. Check where it will be installed, press **Install**, then press **Accept and start**. Choose Yes if Windows asks for permission.
2. Scan the QR code with your everyday phone. If the PC and the phone show the same number, press **Allow** on the PC.
3. Scan the next QR code with your spare phone and allow it in the same way, then log in to Tailscale on it.
4. Test turning on your PC from your phone. Then you are ready.

You can also start with the phone app. It looks for a PC on the same Wi-Fi and shows you what to do next.

<details>
<summary>No spare phone yet?</summary>

You can still use WakeRidge on your home Wi-Fi. Add a spare phone later to use it away from home. Connecting an AI also needs a spare phone.

</details>

<details>
<summary>To connect more PCs</summary>

- **A PC in the same home:** Install WakeRidge on it, then scan the QR code with your everyday phone.
- **A PC in another place, such as an office:** Do the same, then connect one spare phone that will stay there.

</details>

## If something does not work

Click a line to see how to fix it.

<details>
<summary><b>The PC does not turn on</b></summary>

1. **Check the network cable.** Connect the PC to your router with a cable. Most PCs cannot be turned on over Wi-Fi.
2. **Is the cable plugged directly into the modem?** If the PC and the home phone are on different networks, the turn-on signal cannot reach the PC. Move the PC's cable from the modem to a free port on your Wi-Fi router.

   <img src="images/cable.png" width="640" alt="Left: the PC is plugged into the modem and the home phone is on the router, so the signal cannot reach the PC. Right: with the cable moved to the router, the signal reaches the PC.">

3. **Run "Test that it works" in the PC program's Settings.** It tells you what to fix. Some PCs turn on more reliably when "Fast startup" in Windows is off.
4. **Check the BIOS setting called Wake-on-LAN.** It may be turned off. If it is hard to find, press "Ask an AI". WakeRidge writes the question for your PC.
5. **Check that your PC supports Wake-on-LAN.** Most desktop motherboards with a network port do. Some laptops, mini PCs and USB network adapters do not. Look for "Wake-on-LAN" or "WOL" in the product specifications or manual.

</details>

<details>
<summary><b>The QR code does not open, or the phone cannot find the PC</b></summary>

1. Check that WakeRidge is open on the PC.
2. Check that the phone is on the Wi-Fi of the same router as the PC. The first connection does not work over mobile data.
3. Press the help button below the QR code on the PC. It checks whether Windows is blocking your phone, and fixes it.
4. If the phone app cannot find the PC, press **+ Add phone** on the PC and scan the QR code.

</details>

<details>
<summary><b>It works at home, but not away from home</b></summary>

1. Check that the home phone is on, charging, and connected to Wi-Fi.
2. Open WakeRidge on the home phone. If it asks you to log in to Tailscale again, log in.
3. Connect your everyday phone to your home Wi-Fi, open the app once, then try again away from home.

</details>

<details>
<summary><b>Only the screen turns off, and the PC does not sleep</b></summary>

This happens when another program is blocking sleep. WakeRidge first tries to solve it by itself. If the PC still cannot sleep, your phone and PC tell you. Press **Fix** on the PC, and choose Yes if Windows asks. You can keep using the other program.

</details>

<details>
<summary><b>Windows shows "Windows protected your PC"</b></summary>

Windows asks because the program is not code-signed yet. If you downloaded the file from this page, press **More info**, then **Run anyway**.

</details>

<details>
<summary><b>The AI does not connect</b></summary>

1. Check that the home phone is on and connected to the internet. The AI turns your PC on and off through this phone.
2. Keep the AI connection screen open in WakeRidge on your phone, and connect again from the AI. The question to allow it appears in the app.
3. If you logged in again on the home phone, or replaced it, the address may have changed. Copy the new address into the AI.

</details>

## Questions and problems

Something not working? Leave a message in [GitHub Issues](https://github.com/Bongbono/wakeridge/issues) or write to [bongbono.dev@gmail.com](mailto:bongbono.dev@gmail.com). If you find a security problem, please do not post it in public. Write to the email address first.

## Open source

WakeRidge is free and open source. The source code is released under the [GNU GPL v3](LICENSE). Anyone can read, change and share it. If you share a changed version, you must also share its source under the same license. To build it yourself, see [BUILDING.md](BUILDING.md) (in Korean).

WakeRidge was made with the help of AI. A person decided what to build, and tried it out and refined it.

**Disclaimer:** WakeRidge was built and reviewed with security in mind, but perfect security cannot be guaranteed. It is free and provided as is. To the extent permitted by law, the developer is not liable for any damage from using it, including hacking, malfunction or data loss. Save your work before you turn off a PC. For the exact terms, see sections 15 and 16 of the [license](LICENSE).

Please also read the [privacy policy](shared/privacy.en.md).

<sub>`PcPower.exe`, `PcPower.apk` and `update.txt` in this repository are used for automatic updates.</sub>
