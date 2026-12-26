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
  - `api/players/`, `api/beatmaps/`, `api/scores/`, `api/rankings/`, `api/media/`, `api/server/` (+ existing `api/admin/`, `api/me/`, `api/oauth/`, `api/users/`)
  - `osu/scores/`, `osu/beatmaps/`, `osu/social/`, `osu/client/` (`OsuWebAuth` lives in `osu/client/` and is `public`) (+ existing `osu/bss/`)
  - `cho/`, `web/`.
- `packets/client/` — **auto-discovered by `ClientPacketEngine`** (`MatchLobbyPackets`, `MatchSlotPackets`, `MatchGameplayPackets`, etc.).
- `packets/server/` — **auto-discovered by `ServerPacketEngine`**.
- `modules/` — domain services: `irc/` (`IrcClient`, `IrcQueryCommands`, `IrcSpecialChannelBridge`, `IrcServer`), `osu/`, `packets/`, `render/`, `recalc/`, `account/`, `admin/`, `api/`, `assets/`, `calculations/`, `datastore/`, `main/`, `spectate/`, `util/`.
- `plugin/` — `PluginHost` starts the PF4J jars in `PLUGINS_DIR` before Javalin is created; `plugin/api/**` is the public plugin interface (`pluginApiJar`): add to it, never move, rename or break it. `PluginFolder` exists in all three servers; keep the copies the same.
- `models/` — Ebean entities (`database/`), API DTOs (`api/`), runtime models (`essentials/`, `osu/`, `direct/`, `engine/`).
- `repos/` — Ebean repositories.
- `server/scheduler/` — scheduled tasks (`BotPresenceTask`, `PlayerCleanupTask`, `RankSnapshotTask`, `SendChannelInfoTask`).

## Hard Invariants & Cross-Repo Contracts
- **ClassGraph discovery:** any handler implementing `io.javalin.http.Handler` with `@Host` + `@Path` must have a public no-arg constructor.
- **Ebean & OpenAPI:** preserve annotation processors in `build.gradle.kts`; do not add `duplicatesStrategy = EXCLUDE` to `shadowJar` (breaks `META-INF/services` merge for MySQL platform).
- **Shared MySQL (`bancho`) & Redis:** `lazer.jar` shares the same DB tables and Redis sorted sets `bjar:leaderboard:<mode>`.
- **Anticheat:** not in this repo. It is the closed plugin `anticheat`; the server only offers hooks (`clientFlags`, `staffAction`, `unrestrictNotice`).
- **Shared replays dir:** bare LZMA `.osr` frames read/written by `bancho.jar`, `lazer.jar`, and `koneko-web`.
- **Optional external deps:** `OsuAPIHandler` and `GeoLocation` must degrade gracefully when `OSU_API_KEY` is blank or the GeoIP download URL is unreachable (`GEO_DB_URL` overrides).
