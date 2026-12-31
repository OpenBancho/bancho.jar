>Not affiliated with osu! or ppy Pty Ltd.
>All rights belong to their respective owners. 

## Roadmap

- [x] Authentication
    - [x] Two-factor codes, also for the API
    - [x] Email verification at sign-up (when a mail server is set up)
- [x] Leaderboards
- [x] Score Submission
    - [x] All Modes Supported
    - [x] RX & AP Support
    - [x] PP Calculation (osu-native, rosu-pp, akatsuki-pp and koohii, chosen in the staff panel)
- [x] Chat
    - [x] Disconnect and Join propagation
    - [x] Sending messages (global/private)
    - [x] Automatic silence for spam (more than 10 messages in 5 seconds)
- [x] Player Handling
    - [x] Presence, Auto Disconnect
    - [x] User Stats (Also RX & AP)
    - [x] Friends
    - [x] Silence Info
    - [x] Privileges
- [x] Bots
    - [x] Bot online Handling
    - [x] Commands
    - [x] Announce on #1
    - [x] Several bots (`BOT_IDS`)
- [x] Multiplayer
    - [x] Referee commands (`!mp make`, `set`, `move`, `team`, `ban`, `addref`, ...)
    - [x] Match history (`/api/v1/get_matches`, `/api/v1/get_match?id=`)
- [x] Tournaments
    - [x] Map pools
    - [x] Sign-up, draw and bracket; `!mp bracket <number>` sends the points of a room there
    - [x] Live scores for streams
- [x] Spectating
- [x] Restriction
- [x] Replay check for staff (taiko, catch and mania): plays a replay against its map and compares the judgements
- [x] Achievements
- [x] Web Redirects
- [x] osu!Direct
- [x] BSS (also for osu!lazer, through `lazer.jar`)
- [x] IRC
- [x] Tourney Client

### Backend

- [x] API
- [x] Action Notifications (Pubsub), see [below](#action-notifications)
- [x] Plugin Framework (`PLUGINS_DIR`; one jar also works for lazer.jar and koneko-web)
- [x] Asset downloading
- [x] Configuration
    - [x] Welcome message and metadata
    - [x] Seasonal & Main Menu Icon
    - [x] .env for Secrets

## IRC

The server ships with a built-in IRC gateway so users can chat from HexChat, mIRC, or IRC bots.

1. Enable it in `.env`:

```env
IRC_ENABLED=true
IRC_PORT=6667
```

2. Connect with any IRC client:
   - **Server**: your bancho host, port `IRC_PORT` (default `6667`)
   - **Nick**: your account username (spaces replaced with `_`)
   - **Server password (PASS)**: your account password (or its MD5 hash)

Supported commands: `JOIN`, `PART`, `PRIVMSG` (channels & DMs, including `!commands`), `LIST`, `NAMES`, `TOPIC`, `WHOIS`, `WHO`, `ISON`, `MOTD`, `PING`/`PONG`, `QUIT`. Chat is fully bridged with in-game players in both directions.

#### Spectating from IRC

You can spectate a live player straight from IRC:
- `JOIN #spec_<nick>` starts spectating that player (spaces in the nick become `_`). The osu! host and any fellow spectators are notified, and spectator chat is bridged both ways.
- `PART` (any of the spectator channel names, e.g. `PART #spec_<nick>`) stops spectating. Disconnecting also stops it automatically.
- Replay frames have no IRC representation, so you follow the session through chat rather than gameplay video.

#### Multiplayer & lobby from IRC

You can also take part in multiplayer chat from IRC (handy for tournament referees):
- `JOIN #lobby` joins the multiplayer lobby chat.
- `JOIN #mp_<id> [password]` (or `JOIN #multi_<id> [password]`) joins a live match's chat by its match id. If the match is password-protected, supply the password as the channel key. Messages are bridged to and from the in-game `#multiplayer` chat, and `!mp` commands work as usual.
- `PART` the same channel name to leave.

Notes:
- Joining a match channel from IRC does not take a player slot; you are a chat participant only.
- You can be in only one match channel at a time; `PART` your current match before joining another.
- Logging in via IRC and the osu! client with the same account at the same time is possible, but a new osu! login kicks the existing session with the same user id.

## Action notifications

Everything staff does is written to `staff_logs`, and at the same moment sent to the Redis channel `openbancho:actions`. A Discord bot, for
example, can listen there instead of asking the database again and again:

```bash
redis-cli subscribe openbancho:actions
```

Each message is one JSON object. `time` is in seconds since 1970, and `from_id` and `to_id` are ids of players:

```json
{"action": "restrict", "from_id": 3, "to_id": 1204, "message": "multiaccounting", "time": 1798761600}
```

## Tournaments

Staff with the privilege `TOURNEY_MANAGER` make a tournament in the staff panel, open the sign-up and draw the bracket. The strongest
players by pp meet as late as possible, and whoever loses is out. For a match, a manager opens a room and writes `!mp bracket <number>`; the
number is in the staff panel. That loads the map pool, starts the best of and sends every point into the bracket. With teams, red is the
upper team.

For a stream, add `https://<your domain>/tournaments/overlay/<number>` as a browser source. It has no background.

### Key Directories

| Directory | Description |
|-----------|-------------|
| `commands` | Bancho command handlers |
| `irc` | IRC gateway (server, sessions, packet translation) |
| `handlers` | Web handlers |
| `models` | Data class files |
| `modules` | Utility classes |
| `packets` | Packet writers/handlers |
| `repos` | Database repository utilities |
| `server` | Application services |

## Acknowledgements

This project builds upon the work of several open-source projects and contributors. We'd like to thank:

- **[7mochi](https://github.com/7mochi)** for developing **[osu-native-jar](https://github.com/7mochi/osu-native-jar)**, **[rosu-pp-jar](https://github.com/7mochi/rosu-pp-jar)** and **[osz2.jar](https://github.com/7mochi/osz2.jar)**.
- **[MaxOhn](https://github.com/MaxOhn)** for **[rosu-pp](https://github.com/MaxOhn/rosu-pp)**, in Java through **[rosu-pp-java](https://github.com/OpenBancho/rosu-pp-java)**.
- **[Francesco149](https://github.com/Francesco149)** for **[koohii](https://github.com/Francesco149/koohii)**, the Java edition of oppai-ng.
- **[ip-location-db](https://github.com/sapics/ip-location-db)** for the free location files.
- **[Lekuruu](https://github.com/Lekuruu)** for maintaining the excellent **[bancho-documentation](https://github.com/Lekuruu/bancho-documentation)**.
- **[osuAkatsuki](https://github.com/osuAkatsuki)** and the **[bancho.py](https://github.com/osuAkatsuki/bancho.py)** project, whose database schema and parts of the server logic served as a foundation for this project (heavily modified).
- **[ekgame](https://github.com/ekgame)** for creating **[bancho-api](https://github.com/ekgame/bancho-api)**, the first Java Bancho implementation, which inspired parts of this project.
