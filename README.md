# Binnacle

A web dashboard for a Paper 26.3 server: player inventories, ender chests, stats and a terrain map.
The dashboard runs on its own, and the plugin sends it data. Ops see every player and all sampled terrain;
others see themselves and the terrain sampled while they were near.

![The dashboard: a terrain map with player positions, the player list and one player's inventory](docs/screenshots/dashboard.png)

![Leaderboards over the map](docs/screenshots/leaderboards.png)

*Made-up players and terrain.*

## What players get
- **Their own page:** inventory, ender chest, stats and the terrain they have explored.
- **Leaderboards:** playtime, blocks, kills, distance and more. Players are listed until they opt out.
- **Shared map:** terrain explored by everyone who chose to share theirs. It can reveal where people build.
- **Public profiles:** opt-in pages at `/player/<name>` with name and stats, open to anyone.
- **Password reset:** run `/claim-dashboard` again and open the link.

Players choose what others see under **Privacy**. Choices are saved in `preferences.json`.

## Download
Get both jars from the [latest release](https://github.com/SalmanYamin1995/Binnacle/releases/latest).
You need a Paper 26.3 server, and Java 25 wherever the dashboard runs.

- `binnacle-dashboard.jar`: the dashboard
- `Binnacle.jar`: the server plugin

## Run the dashboard
Anywhere with Java 25. PowerShell:

    $env:BINNACLE_SECRET = "<random string, 16+ characters>"
    java -jar binnacle-dashboard.jar

Or with Docker, after [building from source](#build-from-source):

    docker build -t binnacle dashboard
    docker run -p 8080:8080 -e BINNACLE_SECRET=<secret> -v binnacle-data:/data binnacle

| Variable | Default | |
|---|---|---|
| `BINNACLE_SECRET` | required | same as the plugin's `secret` |
| `PORT` | `8080` | |
| `BINNACLE_BIND` | `0.0.0.0` | `127.0.0.1` to accept only this machine |
| `BINNACLE_DATA` | `data/players.json` | last known player state |
| `BINNACLE_SECURE_COOKIE` | `false` | set `true` when served over HTTPS |
| `BINNACLE_TRUST_PROXY` | `false` | set `true` behind a reverse proxy that sets `X-Forwarded-For` |

**On the internet, put it behind HTTPS** (a reverse proxy or your host's TLS). Over plain HTTP,
the secret and passwords can be read in transit.

## Item icons
Icons for Minecraft 26.3 items are built in. A few items the game renders as 3D models, such as chests and
shields, get a drawn icon instead.

To use other textures, or to add the game's font to inventory text, extract them from your own client:

    java -cp binnacle-dashboard.jar dev.binnacle.dashboard.IconExtractor <path to client jar> data/icons

Files in `BINNACLE_ICONS` (default: an `icons` folder next to the data file) replace the built-in ones.

## Install the plugin
1. Copy `Binnacle.jar` into the server's `plugins/` folder and start the server once.
2. In `plugins/Binnacle/config.yml` set `dashboard-url`, `secret`, and `public-url` if players use a different address.
3. Restart. Players type `/claim-dashboard`, open the link, sign in or create a web account, and confirm.
   `/dashboard` gives the address.

The dashboard shows each player's stats (playtime, deaths, kills, distances, blocks mined and more).
Every one is tracked by default; switch any off under `stats` in `config.yml` and restart. A config from
an earlier version has no `stats` section, which also means all are tracked. After upgrading, replace both
jars.

Accounts, claims and the map are stored next to `BINNACLE_DATA`; back up that folder.
In offline mode anyone can join under any name, so claims (and op access) cannot be trusted.

Permissions: `binnacle.use` (everyone), `binnacle.viewall` (ops). A player who is offline sees everyone only
if they are a server operator; `binnacle.viewall` granted by a permissions plugin applies while they are online.

On a busy server, `update-ticks` (default 20, once a second) sets how often players are read on the main thread.
A config from an earlier version may still say 2; raise it. `join-notice` tells players what is shown.

## Build from source
Needs Java 25.

    ./gradlew build

- `dashboard/build/libs/binnacle-dashboard.jar`
- `plugin/build/libs/Binnacle.jar`

## License
[MIT](LICENSE), except the item textures in `dashboard/src/main/resources/icons/`. Those belong to Mojang
and are not covered by it. Binnacle is not affiliated with Mojang or Microsoft.
