# GummyFin

<p align="center">
  <img src="res/drawable-xhdpi/tv_icon.png" alt="GummyFin jellyfish icon" height="200">
</p>

A client for Jellyfin servers on Fire TV and Android: a small full-screen app that shows your Jellyfin server's own web client, the way the LG webOS app does. It runs on Fire TV, Android TV, phones and tablets. GummyFin is an independent project, not made or endorsed by the Jellyfin project.

Everything on screen comes from your server, so web client updates and plugins that add scripts to it (such as Now and Next) work without updating the app.

- TV: the TV layout at the same size as on LG TVs, driven by the remote
- Phone and tablet: the mobile layout
- Finds servers on the local network, remembers the last one, and keeps retrying while a server restarts
- A phone that moves between mobile data and Wi-Fi has its connection measured again, so the server doesn't keep converting video for the slower one
- Leaving the app on a TV stops the video, so no tuner or transcode is left running

## Install on a Fire TV

You don't need to root anything or use a computer. It takes about five minutes with the remote.

**Check first:** go to **Settings > My Fire TV > About**. If the software version says **Fire OS**, carry on. If it just says **OS** and a number starting with 1, your Fire TV runs Vega OS and can't install this app.

### 1. Turn on Developer options

If **Settings > My Fire TV** already lists **Developer options**, go to step 2.

1. Go to **Settings > My Fire TV > About**.
2. Highlight the name of your Fire TV (the first item) and press **OK** seven times.
3. Press **Back**. **Developer options** is now in the list.

### 2. Get the Downloader app

1. On the home screen, search for **Downloader** and install it. It's free, with an orange icon.
2. Go to **Settings > My Fire TV > Developer options > Install unknown apps**.
3. Select **Downloader** so that it says **On**.

### 3. Install GummyFin

1. Open **Downloader**. If it asks to access your files, choose **Allow**.
2. In the address box, enter:

   ```
   github.com/tescophil/gummyfin/raw/main/gummyfin-firetv.apk
   ```

3. Select **Go** and wait for the download.
4. Choose **Install**, then **Done**.
5. Downloader offers to delete the file it saved. Choose **Delete**, as it's no longer needed.

### 4. Connect to your server

1. Open **GummyFin** from **Your apps & channels**.
2. Pick your Jellyfin server if it's listed. If not, type its address, such as `192.168.1.10:8096`, and choose **Connect**.
3. Sign in with your usual Jellyfin user name and password.

To move GummyFin nearer the front, highlight it on the home screen, press **Menu** (the button with three lines) and choose **Move**.

### Updating

Repeat step 3. The address always gives you the latest version, and it installs over the old one, so you stay signed in.

### Removing it

Go to **Settings > Applications > Manage Installed Applications > GummyFin** and choose to uninstall it.

### If something goes wrong

| Problem | Try this |
|---|---|
| Downloader says it isn't allowed to install apps | Turn it on under **Install unknown apps** (step 2) |
| "There was a problem parsing the package", or the app won't install | Check that the address ends in `gummyfin-firetv.apk`, and that your Fire TV isn't on Vega OS |
| No servers are listed | Type the address. Docker setups often don't answer the search |
| It keeps saying "Trying again" | Check that the server is on and that its address works in a web browser on the same network |
| The home screen picture has grey sides | That's normal. Fire TV shows apps from outside the Appstore as a square icon on a grey tile |

## Install on a phone, tablet or Android TV

1. On the device, open [gummyfin.apk](https://github.com/tescophil/gummyfin/raw/main/gummyfin.apk) in the web browser.
2. Open the downloaded file. If asked, allow the browser to install apps.
3. Choose **Install**.

On an Android TV, use the Downloader app as above, with the address `github.com/tescophil/gummyfin/raw/main/gummyfin.apk`.

## Install from a computer

If you'd rather use ADB, turn on **ADB debugging** in Developer options, then run:

```
adb connect FIRE_TV_IP_ADDRESS:5555
adb install -r gummyfin-firetv.apk
```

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
