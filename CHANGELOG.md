# Changelog

The section for each version becomes the description of its GitHub release.

## 1.6.0

### ✨ New
- **Replies:** answer a message in the game, on the web page or on Discord. The message you answer shows in small letters above yours. In Minecraft, open the chat and click the message.
- **Reactions:** put an emoji on a message, and everyone sees it in all three places.
- **Edit and delete:** point at your own message in the game or on the web page and press the pen or the bin. It changes for everyone, and on Discord too. If a message is changed or deleted on Discord, the game follows.
- **Private messages:** `/msg` also reaches people who are only on the web page, and they can write back.
- **Chat history:** when you join, you see the last messages. Operators can turn it off in `/qr settings`.
- **Missed pings:** if someone pings you while you're away, you see it when you join.
- **Favorite emojis:** right-click an emoji in the picker, in the game or on the web page. Favorites come first.
- **More for connected Discord accounts:** what you write on Discord shows your player's name and head. Private messages reach you on Discord while you're away, and you can answer there. You can log in to the web page with Discord, and `/vote` on Discord counts as your vote while you're playing.
- **Discord DMs in the chat (test):** open the chat and press **DMs** to read and write your Discord DMs from your own account. See who's online and what they're playing, search your friends, reply, and edit or delete your own messages. To react, a button opens the message in Discord. The **Voice** page joins voice channels on this Minecraft server's own Discord through your Discord app, and you stay logged in until you press **Log out**. The server never sees them. Discord only gives games the last 3 days of messages. This only works on Windows for now.
- **Hide friends (test):** point at a friend in the DMs tab and press the **x**. They disappear from the list, and you get no messages or calls from them in Minecraft. They won't know. **Hide all** hides everyone, so you can bring back only the people you want. Nothing changes on Discord.
- **GIFs and pictures in DMs (test):** GIFs from Tenor, GIPHY and KLIPY, and links to pictures on Discord, show right in the chat. Discord doesn't give uploaded photos to games, so those get a button that opens them in Discord.
- **Calls with a friend (test):** press **Call** in a DM to talk with your microphone. Your friend needs QuietRestart too, and has to be logged in to the DMs tab. A sign stays on your screen for as long as the call lasts.
- **Discord channels in the game (test):** the **Servers** page of the DMs tab shows more channels from the Discord server that your chat is connected to, with pictures and GIFs, and you can write in them. Whoever manages the server's Discord bot picks them under `/qr settings` > **Discord** > **Bot and channel**. Everyone on the Minecraft server can read and write in those channels. If you connected your Discord account with `/qr login`, your messages there show your Discord name and picture, and you can edit and delete them.
- **Discord channels on the web page:** the same channels are above the chat there once you log in. You can write, edit, delete and send GIFs.
- **More bot commands:** `/stats` and `/top` for play time, deaths and more, `/world` for the day and the weather, `/mod` for the download, and `/help`. People who can manage your Discord server can use `/announce` to show a message in big letters in Minecraft.
- **Better bot status:** it shows who is playing, a running vote, or when the server restarts, and its dot changes color.
- **Game icon (test):** while you're logged in there, your Discord profile shows that you're playing Minecraft with QuietRestart. It shows how many players are online but never which server, and **Icon** in the DMs tab turns it off.
- **Wiki:** the web page explains every feature and command, and you can search it.
- **Choose your features:** `/qr features` lets you turn off what you don't want, like Discord DMs or the chat features, in your own game. Operators can do the same for the whole server, including the Discord bot, `/fm` and the web page. **Restarts only** turns off everything else at once.
- **Update channel:** choose **Beta** in `/qr settings` to get test versions early. **Stable** only gets finished ones. The server and every player choose their own.

### 🔧 Improved
- **Emoji picker:** larger emojis, and a preview with the name of the one you point at.
- **DMs tab:** a new look, with round profile pictures, unread counts, a line between days, smooth scrolling and clearer buttons.
- **Channels load faster:** names are there before you click, in Discord's own order and with their emojis.
- **Calls:** you can deafen as well as mute, hanging up no longer crashes the game, and a call that fails says why.
- **Command suggestions:** the **Server** and **DMs** tabs move out of the way while you type a command. The DMs tab doesn't take commands any more.

## 1.5.23

### ✨ New
- **Connect your Discord account:** type `/qr login`, open the link and press **Connect Discord**. When someone pings you or replies to you in the connected channel, you hear a bell in Minecraft and your name lights up. It works the other way too: `@` and your Minecraft name pings you on Discord. The person who set up the bot adds one address to it first, and the web page shows them which. After that, players who haven't connected get a message about it when they join, three times at most.

## 1.5.22

### ✨ New
- **Ping people:** type `@` in the chat, in Minecraft or on the web page, and pick someone from the list. People on your Discord server get a real ping there. Players in the game hear a bell, and their name lights up. It never pings everyone or a role, and **Pings** in `/qr settings` > **Discord** turns off pings to Discord.
- **GIF categories:** the GIF picker now opens with popular GIFs and categories to browse.
- **Saved GIFs:** click the star on a GIF to keep it under **Saved**. To save one from the chat, right-click it in Minecraft, or click its star on the web page. So you can post your Discord favorites in the connected channel and save them. Minecraft and the web page each keep their own list.

### 🔧 Improved
- **More Discord emojis:** you can use the emojis of every Discord server your bot is in, not just the one with the chat.

## 1.5.21

### ✨ New
- **Emoji picker:** click the smiley next to the chat's text box, in Minecraft or on the web page. Search by name, or browse the groups, your recent ones and your own Discord server's emojis. Hold Shift to pick more than one.
- **GIF picker:** click **GIF** next to it to search KLIPY and send a GIF. It shows in Minecraft, on the web page and on Discord. It needs a free key from KLIPY first: an operator clicks **GIF** in Minecraft and follows the steps there.
- **A secure web page:** the web page can now use https, so browsers stop calling it "Not secure". It's free: make a name on [duckdns.org](https://www.duckdns.org), then open `/qr settings` > **Web** > **Secure with https**. The certificate renews itself, and old links still work.

## 1.5.20

### ✨ New
- **Hide the restart bar:** turn off **Restart bar** in `/qr settings` > **My game** to hide the bar at the top and the large last seconds. It only changes your own game, and the chat still warns you before a restart.

## 1.5.19

### ✨ New
- **Pictures and GIFs from Discord:** they show right in Minecraft's chat and on the web page, and GIFs move. That includes stickers and Discord's GIF button. Click one to open it. Pictures marked as spoilers stay hidden behind a link.
- **Emojis:** Discord's emojis show in color in Minecraft and on the web page, including your own server's and moving ones. Players can write them by name too, like `:fire:` or `:your_emoji:`, and they also work on Discord.
- **Download button on the web page:** new players get the same version of the mod the server uses.
- **Chat pictures** in `/qr settings` > **My game** turns all of this off for you.

### 🔧 Improved
- **Better `/status` on Discord:** it shows who is playing, how fast the server runs, its memory and icon, and a countdown that keeps counting before a restart. **Refresh** brings it up to date.
- **New countdown, in the game and on the web page:** a smooth bar that turns from green to amber to red. The last ten seconds go out one by one, and the last five show large in the middle of the screen while you play.
- **Links on the web page** can be clicked.

## 1.5.18

### ✨ New
- **Commands for your Discord bot:** `/players` and `/status` for everyone, and `/restart` and `/cancel` for people who can manage your Discord server. Turn them off in `/qr settings` > **Discord**.

### 🔧 Improved
- **Discord badge in the chat:** messages from Discord have a small Discord logo next to the name.
- **Discord pictures on the web page:** people writing from Discord show with their profile picture there too, like in the game.

### 🐛 Fixed
- **Player names and heads on Discord:** they start showing by themselves once your bot may manage webhooks. Until then, messages show the head on a card, and the bot's page tells you what's missing.

## 1.5.17

### ✨ New
- **Connect the chat to Discord with your own bot:** messages from the game show in your Discord channel with the player's name and head, and messages from the channel show in the game with their Discord picture. Joins, deaths, advancements, restarts and the server going online or offline are posted too. Paste your bot's token and click the channel in `/qr settings` > **Discord**.
- **Discord tab in `/qr settings`:** choose what gets posted. Only the operator who connected the bot can see it.

### 🐛 Fixed
- **Muting sounds mutes everything:** button clicks and the screen's music are now silent too, not just the vote and countdown sounds.
- **Update checks try again:** if GitHub drops the connection, the check is repeated right away instead of hours later.

## 1.5.16

### ✨ New
- **Log in for `/fm`:** type `/fm login` and click the link. The DJ Scratch website asks if the player is yours, and one click links your music. You don't have to type your name any more. `/fm logout` unlinks it.

### 🔧 Improved
- **`/qr login` is a link:** click it and the web page opens with your code already filled in. It works without setting an address first. You can still copy the code to log in on your phone.

## 1.5.15

### ✨ New
- **Player heads in Minecraft's chat:** messages, joins, deaths and votes show the player's head, and new messages slide in smoothly. Messages from the web page show the head of whoever wrote them, even if they aren't in the game. You can turn it off in `/qr settings` > **My game**.
- **Commands on the web page:** log in and type `/` in the chat box. Commands run as you, with the same permissions you have in the game, and only you see the answer. Operators can turn this off with **Web commands**.
- **Settings on the web page:** operators can change the server's QuietRestart settings in the new **Settings** tab.
- **Page stays useful while the server is off:** an open page shows that the server is restarting, about how long it will take, and reconnects by itself. With an `https` address it also opens while the server is off.

### 🔧 Improved
- **New look for the web page:** a cleaner layout with a countdown ring, animations, message times and a phone version.
- **Cleaner chat lines:** names are coloured, and web messages have a small **web** label instead of **[Web]**. The grey "Server message" and "Unsigned message" bars beside the chat are gone.
- **Names in the vote bar:** you see the name of everyone who voted next to their head, in the game and on the web page.

## 1.5.14

### ✨ New
- **Chat on the web page:** anyone who opens the page can read the game's chat, and players who log in can answer from there. Messages from the page show up in the game with **[Web]** in front. Private messages stay private. Operators can turn it off in `/qr settings` > **Web**.
- **Log in with your player:** type `/qr login` in the game to get a code that works once. No passwords. `/qr logout` logs you out everywhere.
- **Player heads:** the web page shows who is online and who voted with their heads.
- **Link previews:** posting the page's link on Discord or another app shows the server's name, how many players are online and a picture.
- **Your own address:** operators can set a nicer address for the page with `/qr address`. The game then gives players a link to click.

### 🔧 Improved
- **Safer restarts from the web:** the shared admin token is gone. Operators log in as themselves, and the game shows who scheduled or cancelled a restart. If you used the token, it no longer does anything.
- **Votes from the web:** they are now your own vote, and you have to be in the game. The page can no longer add an extra vote.

## 1.5.13

### ✨ New
- **Changelog any time:** see what changed in every version, not only when an update is waiting. Type `/qr changelog`, or press **What's new** in the settings.

### 🔧 Improved
- **Web console port:** the settings page now says that a port you add in your host's panel only opens once you restart the server from that panel.

## 1.5.12

### ✨ New
- **Restart through host:** a new switch in `/qr settings` for servers on Linux hosts. It closes the server completely and lets your host start it again, so the uptime in the host's panel resets. It only works if your host restarts crashed servers by itself. If yours doesn't, start the server by hand once and the switch turns itself off.

### 🔧 Improved
- **What's new:** the page is easier to read, with a card for each change and a colour for new, improved and fixed things.
- **Web console port:** the settings page now says what to do when the web page doesn't open on a hosted server.

## 1.5.11

### ✨ New
- **Web console settings in the game:** `/qr settings` has a new **Web** page where operators can turn the web console on or off, change its port and set its admin token. Changes work right away, with no restart needed.

### 🐛 Fixed
- **Server settings that didn't stick:** a change saved with `/qr settings` could sometimes switch back to the old value.

## 1.5.10

### 🐛 Fixed
- **Sign-in failing after an update:** with Modrinth App's sandbox on, the update button reopened Minecraft without a working login ("Account authentication failed"). Now it closes the game and asks you to press Play in Modrinth. Other launchers still reopen the game by themselves.

## 1.5.9

### ✨ New
- **Server settings in the game:** operators can change the server's rules right in Minecraft. They are saved to the server's config and work right away, with no restart needed.
- **One settings page:** `/qr settings` opens it, and so does **Config** in the Mods menu. "My game" has updates, sounds, music and theme, and operators also get "Server".

## 1.5.8

### ✨ New
- **Linux servers and game hosts:** after an automatic restart, the server keeps the same process and console. Hosting panels should keep showing it as online, and it can restart inside a container. Before, it could stay off.

### 🔧 Improved
- **Less memory after a restart:** under MCSS and other Windows panels, the old server gives its memory back instead of holding on to about 1 GB.

## 1.5.7

### 🐛 Fixed
- **MCSS and other Windows server panels:** the server stays online in the panel after an automatic restart, and its console and Stop button keep working. Before, the panel said offline and pressing Start gave an error.

## 1.5.6

### ✨ New
- **Servers update by themselves:** once a new version has downloaded, the server warns everyone, restarts after a minute and comes back updated. Turn this off with `restartServer` in the config.
- **Players update along with the server:** their game downloads the same update during the countdown, then asks them to restart Minecraft when the server closes.

## 1.5.5

### ✨ New
- The vote bar shows the head of everyone who has voted, and how many votes are still needed.
- Servers with `online-mode=false` now show players' real skins. Turn this off with `realSkins` in the config.

### 🔧 Improved
- The server console says when it checks for, downloads and installs an update.

### 🐛 Fixed
- Windows servers now start again after an automatic restart. Before, they only shut down.

## 1.5.4

### ✨ New
- **Restart Minecraft** in the update pop-up now opens the game again by itself.
- **What's new** shows the release notes inside Minecraft.

### 🔧 Improved
- The update pop-up now says which mod is being updated, and matches the settings page.

## 1.5.3

### 🔧 Improved
- After an update, the old version is deleted when Minecraft or the server closes, instead of on the next start.

## 1.5.2

### ✨ New
- **Mods menu page:** select QuietRestart in the Mods list and press **Config** to check for updates and change your settings.
- **Update pop-up:** when a new version has downloaded, a pop-up asks you to restart Minecraft before you play.
- Forge's Mods list now shows an icon when QuietRestart is out of date.

### 🔧 Improved
- You can check for updates yourself, even with automatic updates turned off.
- If an update doesn't load after a restart, the pop-up tells you and lets you keep playing.
- Every release now has a description like this one.

## 1.5.1

### ✨ New
- The title screen shows a button when an update is ready.

### 🔧 Improved
- The small update message now only appears while you're in a world.

## 1.5.0

The first public release, with everything added since 1.1.0.

### ✨ New
- **New look:** a redesigned restart screen, vote bar and web console, with four themes.
- **`/fm`:** posts the song you're listening to in chat, with its cover and links. Powered by [DJ Scratch](https://dj-scratch.is-a-fullstack.dev).
- **Automatic updates:** new versions download from GitHub and start with the next restart.
- **Server list countdown:** the server list says "Restarting in 42s" before a restart.
- **Operator tools:** schedule a restart with your own message, or pause voting.
- Background music, sounds, confetti and other animations, with buttons to turn the music and sounds off.
- Press **K** to open the restart screen.
- Players can take back their vote.
- The voting and empty-server rules can be changed in `config/quietrestart-common.toml`.

### 🔧 Improved
- The restart screen fits every GUI scale.
- The vote bar is smaller and stays below boss bars.
- The web console works on phones.

### 🐛 Fixed
- An empty server no longer restarts over and over when nobody has joined.
- An empty-server countdown stops when someone joins.
- Someone on the web console can no longer restart the server alone. A player in the game has to start the vote.
- The first countdown message no longer appears twice.
- The vote bar no longer stays on screen after you leave a server.
- The missing logo is back.
