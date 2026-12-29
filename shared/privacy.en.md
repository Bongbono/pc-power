# WakeRidge Privacy Policy

Effective date: December 30, 2026

WakeRidge is a Windows program and an Android app that let you turn your own PCs on and off from your phone. The developer runs no servers. The app and the program send nothing to the developer and contain no ads or analytics.

## What is stored on your devices
- PC: the names of the PC and its place, the names and connection keys of linked phones, the names and addresses of your other PCs, the names and recent actions of linked AIs, settings, an activity log (up to 500 KB), and the last 30 days of history (when it was turned on or off, by whom, and why if it failed).
- Phone: the names, places, addresses and connection keys of linked PCs, and settings. The home phone also keeps its Tailscale sign-in, the names and recent actions of linked AIs, and the last 30 days of history. This is kept where only the app can read it and is left out of Google backups.

## What your devices send each other
Your PC and linked phones exchange the following to turn PCs on and off, show their status and help fix problems.
- Device and place names, whether a PC is on, how it turns off, and program versions
- The PC's network card address, motherboard name and wake-up check results
- The home phone's battery status and connection addresses
- History

## What other companies receive
- Tailscale: used to connect from outside your home. When you sign in to Tailscale on the home phone, Tailscale handles your account, device name and connection data under its own policy. That phone's connection address also appears in public certificate logs. When you tap "Why isn't it working?", the app also visits Tailscale's status page to see whether Tailscale has an outage. That page receives connection details such as your IP address and the app name. Policy: https://tailscale.com/privacy-policy
- GitHub: contacted to check for and download new versions. GitHub receives connection data such as your IP address and the program's name. You can turn off automatic updates in Settings. Policy: https://docs.github.com/site-policy/privacy-policies/github-general-privacy-statement
- Microsoft: during the first setup, the PC contacts Microsoft's test address to see whether the internet works.
- AIs you link: only if you link one. That AI service can see each PC's name, place, ID, whether it is on and how it turns off, and can turn it on or off. It cannot see your history. The service handles this under its own policy. You can unlink it at any time.
- Google: if you press "Search the web" in the troubleshooting help, Google is searched for your motherboard's name.

Your information is not sold or used for advertising.

## Permissions the app uses
- Network and Wi-Fi: to find and connect your PC and phones.
- Notifications and running in the background: so the home phone can wait for requests, and to tell you about new versions.
- Installing apps: to install new versions.
- The app does not use your camera, location, contacts or stored files.

## Keeping and deleting
Information stays on your devices until you delete it.
- Phone: uninstalling the app deletes its data.
- History: entries older than 30 days are deleted automatically, and you can delete it any time on the History page.
- PC: turn on "Also delete phone connections and settings" when you uninstall.
- Tailscale: remove the home phone (its name starts with home-) in the Tailscale admin console.
- AI: unlink it in Settings, and remove the connection in that AI service too.

## Children
The app is not directed at children and does not knowingly collect children's information.

## Changes and contact
If this policy changes, this document and its date will be updated, and important changes will be shown in the app. For questions, write to bongbono.dev@gmail.com. Your address and message are used only to reply.
