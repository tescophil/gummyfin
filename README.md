# GummyFin

<p align="center"><img src="res/drawable-xhdpi/banner.png" alt="GummyFin" width="480"></p>

A client for Jellyfin servers on Fire TV and Android: a small full-screen app that shows your Jellyfin server's own web client, the way the LG webOS app does. It runs on Fire TV, Android TV, phones and tablets. GummyFin is an independent project, not made or endorsed by the Jellyfin project.

Everything on screen comes from your server, so web client updates and plugins that add scripts to it (such as Now and Next) work without updating the app.

- TV: the TV layout at the same size as on LG TVs, driven by the remote
- Phone and tablet: the mobile layout
- Finds servers on the local network, remembers the last one, and keeps retrying while a server restarts
- Leaving the app on a TV stops the video, so no tuner or transcode is left running

## Install

Two downloads, always the latest version. They are the same app, but Fire TV needs its home screen picture set differently.

- **Fire TV:** [gummyfin-firetv.apk](https://github.com/tescophil/gummyfin/raw/main/gummyfin-firetv.apk)
- **Phones, tablets and Android TV:** [gummyfin.apk](https://github.com/tescophil/gummyfin/raw/main/gummyfin.apk)

On a phone or tablet, open the APK and allow the install. On a TV, use the Downloader app with the link above, or turn on ADB debugging in Developer options and run this from a computer on the same network:

```
adb connect TV_IP_ADDRESS:5555
adb install -r gummyfin-firetv.apk
```

Then pick your server from the list, or type its address, such as `192.168.1.10:8096`.

## Remote buttons

| Button | Does |
|---|---|
| Arrows, OK, Back | As usual. Back on the home screen closes the app |
| Play/Pause, Rewind, Fast forward, Channel up/down | Sent to the player |
| Menu | The blue button (full guide in Now and Next); anywhere else it opens the app menu |
| Hold Menu, or hold Back | App menu: guide, subtitles, favourites (when a video is open and Now and Next is installed), reload, change server, close |

Coloured buttons, Info, Guide and Captions also work on remotes that have them.

## Limits

- New: working on a Fire TV, not yet tried on a wide range of devices.
- Android only. Fire TV devices that run Vega OS can't install it.
- Video plays through the system WebView, so formats depend on the device. No Dolby Atmos passthrough, and 4K is shown at the resolution the box draws its menus (normally 1080p).
- HTTPS needs a certificate the device already trusts.

## Building

`./build.sh` on Debian or Ubuntu; the packages it needs are listed at the top. Signing needs `keystore/release.jks` and `keystore/password.txt`, which are not in git. Updates only install over an existing copy when signed with the same key.
