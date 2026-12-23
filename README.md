**English** · [Русский](README.ru.md)

# 🔴 LiveRadar — YouTube · Twitch · Kick

<p>
  <a href="https://github.com/anridro/liveradar/releases"><img alt="Total downloads" src="https://img.shields.io/github/downloads/anridro/liveradar/total?label=Downloads&color=2ea043"></a>
  <a href="https://github.com/anridro/liveradar/releases/latest"><img alt="Latest release downloads" src="https://img.shields.io/github/downloads/anridro/liveradar/latest/total?label=Latest"></a>
  <img alt="Page views" src="https://hits.sh/github.com/anridro/liveradar.svg?label=Views&color=1f6feb">
</p>

Get notified when a channel you follow goes live. Choose a phone, a browser or an always-on server. The linked setup guides are in Russian.

**[Download the latest release](https://github.com/anridro/liveradar/releases/latest)** · [Installation guide](INSTALL.md) · [Try it in your browser](https://anridro.github.io/liveradar/)

## Choose a version

| Platform | What you get | Setup |
|---|---|---|
| 📱 Android | Lite or BIG, notifications and a home screen widget | [APK](https://github.com/anridro/liveradar/releases/latest) · [Guide](android/README.md) |
| 🌐 Browsers | Chrome, Edge, Yandex Browser, Opera and Firefox | [ZIP or XPI](https://github.com/anridro/liveradar/releases/latest) · [Guide](INSTALL.md) |
| 🖥️ NAS / Docker | 24/7 monitoring, Telegram bot and web interface | [NAS guide](nas/README.md) |
| 📡 Routers | Entware or OpenWrt with a Telegram bot | [Router guide](router/README.md) |

> [!WARNING]
> The router build is experimental and has not been tested on physical hardware. Install and use it at your own risk.

The [web version](https://anridro.github.io/liveradar/) monitors streams while the tab is open. It requires your own YouTube API key.

## Downloads and installation

- **Android** — choose the Lite or BIG APK. Both can run independently of a PC or server. BIG bundles ByeDPI for networks where YouTube is throttled.
- **Chromium** — extract `LiveRadar-...-chrome.zip` and load the unpacked extension.
- **Firefox** — install the Mozilla-signed `LiveRadar-...-firefox.xpi` for persistent use.
- **NAS and routers** — follow the platform guide above. No APK or browser extension is required.

[Browser installation and updates](INSTALL.md) · [Chromium source](extension/) · [Firefox source](firefox/)

## Features

- Add YouTube handles or links using `/@handle`, `/channel/UC…`, `/c/…` or `/user/…`. For Twitch and Kick, use the channel URL or `twitch:name` and `kick:name`.
- See the platform, stream title, category or game, viewers, start time and elapsed time. Hide a live stream until it ends without removing the channel. Removing a channel requires confirmation in settings.
- Paste multiple links or load a text file. Import and export channel lists as TXT or JSON between the extension and the server. Duplicate detection recognizes different URLs for the same channel.
- Set a check interval of 1–60 minutes in the extension or 5 minutes to 3 hours on Android. Pause for 30 minutes to a day or stop scheduled checks and alerts. Manual checks remain available. Quiet hours mute alerts while monitoring continues.
- Choose Radar, Night, Twitch, Kick, Ocean, Sunset, Graphite, Terminal, Linux, Old Paper, Glass, Aero, iOS or Macintosh themes. Adjust colors, fonts and transparency, plus blur in the extension.
- On Android, validate links, manage channels, customize the layout and follow live streams from the home screen.
- Check for updates daily and see the version and repository link. From 2.0.0 onward the components share a version number.

### Polling and API keys

YouTube and Twitch work without keys in the installed clients. The server usually requires a free [Kick API key](nas/README.md#kick-подключение-ключ-api).

YouTube checks are staggered. The minimum interval is 5 minutes for up to 20 channels, 10 for up to 40, 15 for up to 80 and 20 for larger lists. LiveRadar checks RSS first and loads channel pages for new videos, scheduled streams or active streams. HTTP 403 or 429 increases the interval up to eightfold until requests succeed again. Twitch and Kick use your chosen interval.

The extension, Android app and NAS server can use your own YouTube Data API v3 key. Enable the API in Google Cloud Console and create a key. The scheduler budgets for 10,000 units per day, roughly one check every nine minutes for 50 channels. If the key fails or the quota runs out, LiveRadar temporarily returns to page checks. Your key stays on your device.

## 🖥️ LiveRadar on a NAS

Run monitoring without an open browser. Telegram notifications include a preview and a Watch button, followed by an end-of-stream notice. Manage channels in the web interface or with `/live`, `/list`, `/add`, `/del`, `/check`, `/interval` and `/export`.

| Host | Setup |
|---|---|
| TerraMaster | [TOS](nas/terramaster/README.md) |
| Synology | [DSM](nas/synology/README.md) |
| Other Docker hosts | [General NAS guide](nas/README.md) |
| No NAS | [Windows, Raspberry Pi or Android](nas/STANDALONE.md) |

The TerraMaster and Synology guides include configurations that fetch the software from GitHub automatically.

## Troubleshooting and feedback

[Open an issue](https://github.com/anridro/liveradar/issues) or use **Self-diagnostics → Send to GitHub** to open a [prefilled report](https://github.com/anridro/liveradar/issues/new?template=bug.yml). It includes version, permissions, network and platform checks but omits channel names. Find diagnostics in the Android overflow menu or Settings → About, at the bottom of extension settings, or on the server web page and via Telegram `/diag`.

## Support the project

LiveRadar is free and ad-free. You can support it on [Boosty](https://boosty.to/anridro). For USDT donations, match the network and address exactly. Transfers to the wrong address or network may be lost.

| Network | Address |
|---|---|
| **TRON (TRC20)** | `TPWYFSkfRvgfuWxnu4uxaJnJhthtBYAEPG` |
| **Ethereum (ERC20)** | `0x0c62fCa2812d196F8502415bE695035ac796d2B2` |

## How detection works

YouTube detection reads `ytInitialData` from the channel streams page and gets start times from the video page. See `parseChannelPage` in `extension/background.js` and `nas/app/server.js`. Twitch uses the site's GraphQL request with a channel-page fallback. Kick uses `kick.com/api/v2/channels/<name>` or the official API with a key. Both use copies of `platforms.js` in `extension/` and `nas/app/`. Site changes can require parser updates.
