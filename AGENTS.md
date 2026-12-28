# bancho.jar — Agent Guide

Java 25 + Gradle 9.0 + Javalin 7.2 + Ebean ORM backend serving osu!(stable) Bancho packets, `/web/*`, IRC (`:6667`), and the REST API (`/api/v1/*`) used by `koneko-web`.

## Build, Test & Run (Windows PowerShell)
```powershell
.\gradlew.bat test jar copyDeps
java --enable-native-access=ALL-UNNAMED -Xms256m -Xmx1024m -cp "build\libs\server.jar;build\libs\lib\*" com.osuserverlist.bjar.App
```
- Unit tests (`./gradlew.bat test`) must stay **100% offline** (no MySQL/Redis/network).
- Local default ports: HTTP `http://localhost:8200`, IRC `localhost:6667` (configured via `.env`).
- Check `sql/base.sql` whenever adding/changing Ebean entity columns — it must stay self-contained for fresh installs.

## Package Map (`src/main/java/com/osuserverlist/bjar/`)
- `App.java` / `Server.java` — startup, DB/Redis init, Javalin/WebEngine wiring, scheduler tasks.
- `handlers/` — **auto-discovered recursively by `WebEngine` via ClassGraph** (`@Host`, `@Path`, `@HttpMethod`):
  - `api/players/`, `api/beatmaps/`, `api/scores/`, `api/rankings/`, `api/media/`, `api/server/`, `api/clans/`, `api/groups/` (+ existing `api/admin/`, `api/me/`, `api/oauth/`, `api/users/`)
  - `osu/scores/`, `osu/beatmaps/`, `osu/social/`, `osu/client/` (`OsuWebAuth` lives in `osu/client/` and is `public`) (+ existing `osu/bss/`)
  - `cho/`, `web/`.
- `packets/client/` — **auto-discovered by `ClientPacketEngine`** (`MatchLobbyPackets`, `MatchSlotPackets`, `MatchGameplayPackets`, etc.).
- `packets/server/` — **auto-discovered by `ServerPacketEngine`**.
- `modules/` — domain services: `irc/` (`IrcClient`, `IrcQueryCommands`, `IrcSpecialChannelBridge`, `IrcServer`), `osu/`, `packets/`, `render/`, `recalc/`, `account/`, `admin/`, `api/`, `assets/`, `calculations/`, `datastore/`, `main/`, `spectate/`, `util/`, `clan/`.
  - `clan/ClanService` — every rule about clans; membership changes run in one transaction with locked rows. Deleting an account goes through it too, so no clan is left without an owner.
  - `account/AccountDeletion` — deletes an account with everything both servers keep about it: tables, pictures, replays. A new table with a player in it belongs in its list.
  - `account/EmailVerification` — new accounts confirm their address before the first login. Only while emails are on; `users.email_verified` is 1 for all older accounts, and for everybody once emails are switched off or the mail server cannot be used.
  - `account/MailSettings` — the mail server: `SMTP_*` in .env, or what a developer saved in the staff panel (`server_settings`, name `mail`). Everything has to work without one. The password never leaves the server through the API.
  - `chat/ChatSpam` — silences whoever floods the chat, in the game and over IRC. Staff are exempt.
  - `multiplayer/MatchHistory` — writes the tables `mp_matches`, `mp_games` and `mp_scores`.
  - `osu/LazerPackage` + `handlers/api/lazer/` — map uploads from osu!lazer. lazer.jar checks the login and passes a one-time ticket over Redis (`bjar:lazer-submission:<ticket>`, header `X-Lazer-Ticket`).
  - `admin/ServerSettings` — the settings of the staff panel, see below.
  - `admin/ProfileContent` — what a player put on their profile. `POST /api/v1/admin/user/profile/clear` (moderators, with a reason) empties it and deletes the uploaded files.
  - The log (`GET /api/v1/admin/logs`) takes `user_id`, `action` and `q` (part of a name) together. For the action `rank`, `to_id` is a beatmap, not a player.
- `plugin/` — `PluginHost` starts the PF4J jars in `PLUGINS_DIR` before Javalin is created; `plugin/api/**` is the public plugin interface (`pluginApiJar`): add to it, never move, rename or break it. `PluginFolder` exists in all three servers; keep the copies the same.
- `models/` — Ebean entities (`database/`), API DTOs (`api/`), runtime models (`essentials/`, `osu/`, `direct/`, `engine/`).
- `repos/` — Ebean repositories.
- `server/scheduler/` — scheduled tasks (`BotPresenceTask`, `PlayerCleanupTask`, `RankSnapshotTask`, `SendChannelInfoTask`).

## Hard Invariants & Cross-Repo Contracts
- **Two-factor codes:** every way to log in has to ask for one. API tokens stay locked (`OAuthToken.awaitingCode`) until the code is confirmed.
- **Referees:** the host and whoever was added with `!mp addref`. A tournament client alone gives no rights in a match.
- **ClassGraph discovery:** any handler implementing `io.javalin.http.Handler` with `@Host` + `@Path` must have a public no-arg constructor.
- **Ebean & OpenAPI:** preserve annotation processors in `build.gradle.kts`; do not add `duplicatesStrategy = EXCLUDE` to `shadowJar` (breaks `META-INF/services` merge for MySQL platform).
- **Shared MySQL (`bancho`) & Redis:** `lazer.jar` shares the same DB tables and Redis sorted sets `bjar:leaderboard:<mode>`.
- **Anticheat:** not in this repo. It is the closed plugin `anticheat`; the server only offers hooks (`clientFlags`, `staffAction`, `unrestrictNotice`).
- **Server settings:** saved in the staff panel, kept as JSON in table `server_settings` (row `game`). Only this server writes it (`ServerSettings`); lazer.jar reads it. The values in `server.toml`, `presence.toml` and `.env` are starting values. What lazer.jar follows too is under `both`. Read a setting when it is needed instead of copying it at startup, so a change works without a restart.
- **New tables and columns:** put them into `sql/base.sql` **and** into the startup step of `modules/datastore/DatabaseManager`, which adds what an existing database lacks.
- **Build info:** the generated file is `bancho-build.properties`. A library brings its own `build.properties`, which would win in the shaded jar.
- **Shared replays dir:** bare LZMA `.osr` frames read/written by `bancho.jar`, `lazer.jar`, and `koneko-web`.
- **Optional external deps:** `OsuAPIHandler` and `GeoLocation` must degrade gracefully when `OSU_API_KEY` is blank or no location file can be downloaded. `GeoDatabase` fetches a free (CC0) country file from two hosts and renews it every month; `GEO_DB_URL` or an own `data/GeoLite2-City.mmdb` come first.
- **pp systems:** `modules/calculations/PpSystem` lists them with the time in which osu! calculated the same: the newest rosu-pp (the default, from [rosu-pp-java](https://github.com/OpenBancho/rosu-pp-java)), osu-native, rosu-pp 3.1.0 and oppai-ng. When osu! changes its pp, the new rosu-pp becomes a new entry and `ROSU_PP`; the old one stays and gets a name with its year. The files `PpSystem`, `PpPlay`, `RosuPp`, `Rosu2025Pp`, `NativePp` and `OppaiPp` are the same in lazer.jar (`calculators/`), and so are the versions of the libraries: change both. The active system is in `server_settings`, row `performance` (`PpSettings`); lazer.jar reads it and hears of a change through the event `pp_system`. Which lazer mods give pp is in `LazerMods` here and in `UserResponseBuilder` there.
- **Recalculation:** `recalc/Recalculation` does it for the scores of both servers, from `/admin/performance` or `--recalc` on the command line (`--recalc players` for the totals only).
