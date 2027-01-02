<div align="center">

<img src="src/main/resources/logo.png" width="112" alt="QuietRestart logo">

# QuietRestart

**Let your players vote to restart the server, chat from a web page, and share what they're listening to.**

[![Release](https://img.shields.io/github/v/release/GamerNation12/QuietRestart?color=1ed760&label=release)](https://github.com/GamerNation12/QuietRestart/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/GamerNation12/QuietRestart/total?color=60cdff)](https://github.com/GamerNation12/QuietRestart/releases)
![Minecraft 1.20.1](https://img.shields.io/badge/Minecraft-1.20.1-ff7fa8)
![Forge 47+](https://img.shields.io/badge/Forge-47%2B-e0a96d)

### [Download the latest version](https://github.com/GamerNation12/QuietRestart/releases/latest)

<a href="https://cdn.jsdelivr.net/gh/GamerNation12/QuietRestart@7cfdc5f/preview/quietrestart-video.mp4"><img src="preview/quietrestart-video.png" width="860" alt="Watch the video: two players vote for a restart, use the web page, share a song and change the settings"></a>

</div>

## What it does

| Feature | What you get |
|---|---|
| 🗳️ **Restart votes** | Press <kbd>K</kbd> and vote. The server restarts once enough players agree. |
| 🔁 **Comes back by itself** | The server closes and starts again on its own, on Windows and on Linux game hosts. |
| ⏱️ **Countdown everywhere** | Players see it on screen, on the web page and in the server list. |
| 🌙 **Restarts when empty** | After everyone leaves, the server can restart while nobody is playing. |
| 💬 **Better chat** | Every message shows the player's head and name. |
| ↩️ **Replies and reactions** | Answer a message or put an emoji on it, in the game, on the web page and on Discord. |
| 🎵 **Your song in chat** | `/fm` posts what you're listening to, with its cover. |
| 🤖 **Discord chat** | Your own bot connects the game's chat to a Discord channel, both ways. |
| 🌐 **Web page** | Chat, vote, run commands, change settings and download the mod from any browser. |
| ⚙️ **Settings in the game** | Operators change the server's rules with `/qr settings`. |
| 🎯 **Choose your features** | Turn off what you don't want with `/qr features`, for your game or the whole server. **Restarts only** keeps just the restarts. |
| ⬆️ **Updates itself** | New versions download from this page, on the server and for every player. |

## A closer look

### Chat with heads and names

Joins, deaths and votes get them too. Messages from the web page have a small **web** label.

<div align="center"><img src="preview/quietrestart-chat.png" width="820" alt="Three chat messages with player heads, one of them sent from the web page"></div>

### Your song with `/fm`

Type `/fm login` once and click the link to log in with [DJ Scratch](https://dj-scratch.is-a-fullstack.dev). Then `/fm` shows your song to everyone.

<div align="center"><img src="preview/quietrestart-fm.png" width="820" alt="A song with its cover, artist and links in chat"></div>

### A web page for your server

Type `/qr login` in the game and click the link. There is no password to remember.

<div align="center"><img src="preview/quietrestart-web.png" width="820" alt="The web page with a running vote, the game's chat and the answer to a command"></div>

### Chat with Discord

Connect the chat to a channel with your own bot:

1. Make a bot on the [Discord Developer Portal](https://discord.com/developers/applications). On its **Bot** page, turn on **Message Content Intent**, save, and copy the token.
2. In the game, type `/qr settings` and open **Discord** > **Bot and channel**. Paste the token and press **Save**.
3. Press **Invite the bot** to add it to your Discord server, then click the channel you want in the list.

Pictures, GIFs, stickers and emojis from Discord show in Minecraft's chat and on the web page. Write emojis by name, like `:fire:` or `:your_emoji:`, and they work everywhere, or click the smiley next to the chat's text box to pick one. **GIF** next to it has categories and a search from [KLIPY](https://klipy.com), once an operator has pasted a free KLIPY key there. Click the star on a GIF to save it. GIFs in the chat can be saved too: right-click one in the game, or click its star on the web page. To bring over your Discord favorites, post them in the channel and save them. GIFs uploaded as a file can't be saved, because their links run out. **Chat pictures** in `/qr settings` turns this off for you.

Type `@` to ping someone, in the game or on the web page, and pick them from the list. People on Discord get a real ping, and players in the game hear a bell. It never pings everyone or a role. **Pings** in the Discord settings turns off pings to Discord.

To hear it in the game when someone pings you on Discord, type `/qr login`, open the link and press **Connect Discord** on the web page. Discord only tells the server your name and account number. This needs one address added to the bot first: the operator who set it up sees it on the web page, and adds it on the bot's **OAuth2** page under **Redirects**. Players who haven't connected are told about it when they join, three times at most. Connected accounts are kept in `config/quietrestart-discord-players.json` on the server.

Your bot also gets commands: `/status`, `/players`, `/stats`, `/top`, `/world`, `/vote`, `/mod` and `/help` for everyone, and `/restart`, `/cancel` and `/announce` for people with **Manage Server** in your Discord server.

The token is like a password. It's only kept in `config/quietrestart-discord.properties` on the server and never sent back to anyone, so don't share that file or type the token in chat. If your server is in offline mode, the connection to it isn't encrypted, so you may prefer to put the token in that file yourself, after `token=`.

The operator who does this is the only one who sees the Discord settings. To change that, edit `manager=` in the same file. Discord gets the players' heads from [mc-heads.net](https://mc-heads.net), and players' games and browsers get pictures from Discord, Tenor, Giphy and Klipy. GIF searches go from there straight to Klipy, with the server's key, so players can see that key. The usual emojis are [Twemoji](https://github.com/jdecked/twemoji), which the game gets from jsDelivr.

### Settings for you and your server

Everyone picks their own theme, music and sounds, and can hide the restart bar. Operators also get the server's settings.

<div align="center"><img src="preview/quietrestart-settings.png" width="820" alt="The My game and Server tabs of the settings"></div>

### Four themes

Spotify, Fluent, Aurora and OLED.

<div align="center"><img src="preview/quietrestart-themes.png" width="820" alt="The restart screen in the Spotify, Fluent, Aurora and OLED themes"></div>

<sub>The video and pictures use BSL Shaders and 3D Skin Layers, which are not part of this mod.</sub>

## Install

1. Install [Forge](https://files.minecraftforge.net/net/minecraftforge/forge/index_1.20.1.html) for Minecraft 1.20.1.
2. Download the jar from the [latest release](https://github.com/GamerNation12/QuietRestart/releases/latest).
3. Put it in the `mods` folder on the server **and** on every player's PC.
4. Start the game and press <kbd>K</kbd>.

You only do this once. After that, the mod updates itself.

## Commands

| Command | What it does | Who |
|---|---|---|
| `/qr` | Opens the restart screen | Everyone |
| `/qr vote`, `/qr withdraw` | Votes, or takes your vote back | Everyone |
| `/qr settings` | Opens the settings page, with the server's rules for operators | Everyone |
| `/qr features` | Turns parts of the mod on or off, for your game or, as an operator, the server | Everyone |
| `/qr changelog` | Shows what changed in every version | Everyone |
| `/qr login`, `/qr logout` | Gives you a link that logs you in to the web page, or logs you out there | Everyone |
| `/qr address <address>` | Sets the web page's own address | Operators |
| `/qr status`, `/qr about` | Shows the current status, or the version | Everyone |
| `/qr schedule <seconds> [reason]` | Schedules a restart | Operators |
| `/qr cancel` | Cancels a vote or restart | Operators |
| `/qr pause`, `/qr resume` | Turns voting off or on | Operators |
| `/qr update` | Checks for a new version now | Operators |
| `/qr discord`, `/qr discord off` | Connects the chat to a Discord channel, or stops it | The operator who connected it |
| `/qr dms [name]` | Opens your own Discord DMs in the chat, with calls, voice channels and GIFs (test, Windows only). The server never sees your DMs | Everyone |
| `/msg <name> <text>` | Writes to one person in the game, on the web page, or on Discord if they connected it and are away | Everyone |
| `/fm login`, `/fm logout` | Links your music with a click, or unlinks it | Everyone |
| `/fm link <name>` | Links a Last.fm or DJ Scratch name by hand | Everyone |
| `/fm` | Posts your current song in chat | Everyone |
| `/fm <name>` | Shows someone else's song, only to you | Everyone |
| `/fm top` | Lists your top 5 tracks | Everyone |

`/quietrestart` works the same as `/qr`.

<details>
<summary><b>Settings</b></summary>

Operators can change the server's rules in the game: type `/qr settings` and pick **Server** or **Web**. They are saved in `config/quietrestart-common.toml`.

On a Linux host, a restart keeps the panel online, so the uptime it shows does not reset. Turn on **Restart through host** if you want it to, and your host restarts crashed servers by itself.

| Setting | Default | Meaning |
|---|---|---|
| `voting.requiredPercent` | 60 | Share of online players that must vote |
| `voting.windowSeconds` | 60 | How long a vote stays open |
| `voting.countdownSeconds` | 30 | Countdown after a vote passes |
| `emptyServer.enabled` | true | Restart when the server is empty |
| `emptyServer.afterSeconds` | 300 | How long it must be empty first |
| `emptyServer.onlyAfterPlayersJoined` | true | Skip this if nobody has joined since the last start |
| `updates.automatic` | true | Download new versions by itself |
| `updates.beta` | false | The update channel. `true` also gets test versions, `false` only finished ones |
| `updates.restartServer` | true | Restart the server after an update, with a warning first |
| `chat.showEarlierMessages` | true | Show players the last messages when they join |
| `offlineMode.realSkins` | true | With `online-mode=false`, show each player the skin of the account with their name |
| `hosting.restartThroughHost` | false | Linux only. Close completely and let the host start the server again |
| `webConsole.enabled` | true | Run the web console |
| `webConsole.port` | 0 | Its port. 0 means `QUIETRESTART_WEB_PORT`, or 8080 |
| `webConsole.chat` | true | Show the game's chat on the page |
| `webConsole.commands` | true | Let logged-in players run commands on the page |
| `webConsole.address` | empty | The page's own address. Set it with `/qr address` |

The server starts itself again after a restart. If your host already does that, start Java with `-Dquietrestart.autoRestart=false`.

</details>

<details>
<summary><b>Web console</b></summary>

The server also has a web page on port 8080, with the restart status, the game's chat and everyone who is online. Anyone who can open the page can read the chat, but private messages never show. Operators can turn it or its chat off and change the port in the game: type `/qr settings` and pick **Web**.

Type `/qr login` in the game and click the link to log in. It works once, for 3 minutes. The link uses the address you joined the server with, so set the page's own address with `/qr address` if you join through something like playit.gg. After that you can write in the chat and vote there, and operators can schedule and cancel restarts and change the settings. Type `/` in the chat box to run a command with the permissions you have in the game. `/qr logout` logs you out in every browser.

If you have a domain that points to the page, type `/qr address mc.example.com`. `/qr login` and link previews then use it.

**To make the page secure (`https`), for free:**

1. Log in at [duckdns.org](https://www.duckdns.org), add a name, and set its IP to your server's.
2. In Minecraft, open `/qr settings` > **Web** > **Secure with https**. Enter the name, paste the token from the top of the DuckDNS page, and turn it on. This means you agree to [Let's Encrypt's terms](https://letsencrypt.org/repository/).

It works on any port. The certificate comes from Let's Encrypt and renews itself, and old `http` links lead to the new address. The server keeps the token and the keys in `config/quietrestart-https.properties`, so don't share that file. Everyone has to log in to the page once more afterwards.

The `QUIETRESTART_WEB_PORT` environment variable still works until you set the port in the game.

</details>

<details>
<summary><b>Build it yourself</b></summary>

You need Java 17.

```
gradlew.bat build
```

The jar appears in `build/libs`. To publish a release, raise `mod_version` in `gradle.properties`, describe the changes in [CHANGELOG.md](CHANGELOG.md), and push to `main`.

</details>

## Credits

Made by [GamerNation12](https://github.com/GamerNation12). `/fm` is powered by [DJ Scratch](https://github.com/GamerNation12/DJ-Scratch), also by GamerNation12.
