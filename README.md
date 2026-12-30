<div align="center">

<img src="src/main/resources/logo.png" width="112" alt="QuietRestart logo">

# QuietRestart

**Let your players vote to restart the server, and share what they're listening to.**

[![Release](https://img.shields.io/github/v/release/GamerNation12/QuietRestart?color=1ed760&label=release)](https://github.com/GamerNation12/QuietRestart/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/GamerNation12/QuietRestart/total?color=60cdff)](https://github.com/GamerNation12/QuietRestart/releases)
![Minecraft 1.20.1](https://img.shields.io/badge/Minecraft-1.20.1-ff7fa8)
![Forge 47+](https://img.shields.io/badge/Forge-47%2B-e0a96d)

### [Download the latest version](https://github.com/GamerNation12/QuietRestart/releases/latest)

<img src="preview/quietrestart-hud.png" width="860" alt="A restart vote running at the top of the screen">

</div>

## What it does

- **Restart votes.** Press <kbd>K</kbd>, vote, and the server restarts once enough players agree.
- **Restarts when empty.** After everyone leaves, the server can restart by itself.
- **Countdown everywhere.** Players see it on screen, and the server list says "Restarting in 42s".
- **Operator tools.** Schedule a restart, cancel one, or pause voting.
- **Music in chat.** `/fm` posts your current song, with its cover, using [DJ Scratch](https://dj-scratch.is-a-fullstack.dev).
- **Updates itself.** New versions download from this page and start with the next restart.

## See it in action

<div align="center">

**The whole mod in 45 seconds**

<img src="preview/quietrestart-tour.gif" width="820" alt="A player votes for a restart, tries the themes, changes the settings and starts a countdown">

**Your song in chat with `/fm`**

<img src="preview/quietrestart-fm.png" width="820" alt="A song with its cover in chat">

**Four themes**

<img src="preview/quietrestart-themes.png" width="820" alt="Spotify, Fluent, Aurora and OLED themes">

**Settings for operators with `/qr settings`**

<img src="preview/quietrestart-settings.png" width="820" alt="The Server and Web pages of the settings">

<sub>The first picture and the song were taken with BSL Shaders and 3D Skin Layers, which are not part of this mod.</sub>

</div>

## Install

1. Install [Forge](https://files.minecraftforge.net/net/minecraftforge/forge/index_1.20.1.html) for Minecraft 1.20.1.
2. Download the jar from the [latest release](https://github.com/GamerNation12/QuietRestart/releases/latest).
3. Put it in the `mods` folder on the server **and** on every player's PC.

## Commands

| Command | What it does | Who |
|---|---|---|
| `/qr` | Opens the restart screen | Everyone |
| `/qr vote`, `/qr withdraw` | Votes, or takes your vote back | Everyone |
| `/qr settings` | Opens the settings page, with the server's rules for operators | Everyone |
| `/qr changelog` | Shows what changed in every version | Everyone |
| `/qr login`, `/qr logout` | Gives you a code for the web page, or logs you out there | Everyone |
| `/qr address <address>` | Sets the web page's own address | Operators |
| `/qr status`, `/qr about` | Shows the current status, or the version | Everyone |
| `/qr schedule <seconds> [reason]` | Schedules a restart | Operators |
| `/qr cancel` | Cancels a vote or restart | Operators |
| `/qr pause`, `/qr resume` | Turns voting off or on | Operators |
| `/qr update` | Checks for a new version now | Operators |
| `/fm link <name>` | Links your Last.fm or DJ Scratch name | Everyone |
| `/fm` | Posts your current song in chat | Everyone |
| `/fm <name>` | Shows someone else's song, only to you | Everyone |
| `/fm top` | Lists your top 5 tracks | Everyone |
| `/fm unlink` | Removes your link | Everyone |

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

Type `/qr login` in the game to get a code for the page. It works once, for 3 minutes. After that you can write in the chat and vote there, and operators can schedule and cancel restarts and change the settings. Type `/` in the chat box to run a command with the permissions you have in the game. `/qr logout` logs you out in every browser.

If you have a domain that points to the page, type `/qr address mc.example.com`. Players then get a link to click, and link previews use it too. The page itself has no encryption, so put it behind something like Cloudflare if you want `https`.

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
