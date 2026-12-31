# Transport

A departure board for the tram and bus trips you take every day: open it and see when the next one leaves, live,
with no searching. Built for one person or household in the Netherlands, as a phone home-screen app.

## What it does

- **Your trips, not a journey planner:** you set up a few trips once ("home to the station", and its way back), each
  with the stops you can get on at and the stops you want to get off at, in order of preference.
- **A home screen that answers at a glance:** a schematic map of the lines that serve your trips, with cards
  underneath showing the next two departures of your main trips. A trip with a way back opens in the direction you
  usually take at this time of day.
- **A live board per trip:** every tram or bus leaving any of your boarding stops that really calls at one of your
  target stops later on, with a countdown (red within 2 minutes, amber within 7), the delay, the platform, and when
  you will arrive and how long the ride takes. It refreshes every 15 seconds and keeps the screen on while open.
- **Honest about outages:** an empty board says whether it is just a quiet moment or the data source is down, and a
  failed request says whether you are signed out, offline, or the server is in trouble.
- **Live map:** tap a departure with a tracked vehicle to see where it is right now on a street map, with the part
  of the route it still has to drive.
- **Lines found by themselves:** the app works out which lines serve each trip from what actually runs, and
  remembers them, so you never type in line numbers.
- **Settings page** (`/settings.html`) to add, edit, reorder and delete stops and trips.
- **Optional hand-drawn map:** replace the automatic map with your own schematic; see
  [docs/map-drawing.md](docs/map-drawing.md).
- **Optional data recorder:** can log live vehicle positions and delays over time, as training data for a future
  arrival-time estimate. No estimate model is included yet, so that part of the board stays hidden.

The pages are in Dutch.

## How it works

- **Backend:** Spring Boot (Java 25) with plain JDBC. It serves two static pages (`index.html` for the board and
  map, `settings.html` for setup) and a JSON API: `/api/trips`, `/api/stops`, `/api/lines`, `/api/board?trip=<id>`,
  `/api/vehicles`, `/api/journey/shape`, and `/api/settings/...` for changes.
- **Departure data:** read from the public departure pages of drgl.nl. For each departure the app looks up the
  journey's full list of stops, so it only shows vehicles that really take you where the trip goes (a destination
  sign names the end of the line, not every stop on the way). Answers are cached briefly (12 seconds per stop), and
  a background job keeps the caches warm.
- **Vehicle positions:** from the public GTFS-Realtime feed of OVapi (a protobuf file of every vehicle's position).
- **Street map:** Leaflet with OpenStreetMap tiles, loaded only when the live map is opened. The browser gets the
  tiles from this app (`/api/tiles/{z}/{x}/{y}`), which fetches them from OpenStreetMap and keeps them on disk (at
  least 7 days, 100 MB at most), so OpenStreetMap never sees who looks at which area.
- **Storage:** PostgreSQL holds the stops, trips, the lines seen serving them, and the optional map drawing. The
  tables are created at start-up when missing (`src/main/resources/schema.sql`). A new database starts empty: add
  your stops and trips on the settings page.
- **Sign-in:** every page sits behind a separate single sign-on service, through the `auth-core` library (a git
  submodule). This app never sees a password; it reads the shared login cookie and asks the sign-in service what
  the visitor may do. `transport:view` allows reading the board, `transport:edit` allows changing stops and trips.
  `version-core` (also a submodule) adds the `/version` endpoint.
- **Health:** `/actuator/health` on its own local-only port, so a deploy tool can check the app is up.

## Running it

You need Java 25 and a PostgreSQL server. There is no frontend build step.

```bash
git clone --recurse-submodules <this repo's URL>
cd transport-service
./gradlew clean build --parallel
```

Create a database and user (the defaults are a database `transport` and user `transport` on `localhost:5432`), then
start the app:

```bash
BASE_DOMAIN=localhost TRANSPORT_DB_PASSWORD=<password> TRANSPORT_TIME_ZONE=Europe/Amsterdam \
  java -jar build/libs/transport-service-1.0.0.jar
```

It listens on http://127.0.0.1:8140, with the health check on port 8141. Every page needs a signed-in visitor, so
you also need the sign-in service running (see the `auth-core` submodule's README for how a service finds it).

A stop is identified by its drgl stop code, plus a name and a position. Trips list the codes of their boarding
stops and target stops, most preferred first.

## Settings

Set these as environment variables (or as the matching Spring properties).

| Name | What it does | Default |
|---|---|---|
| `BASE_DOMAIN` | The domain the app and the sign-in service live under; the login cookie is shared under it. Use `localhost` locally. Required. | none |
| `TRANSPORT_DB_URL` | The PostgreSQL connection address. | `jdbc:postgresql://localhost:5432/transport` |
| `TRANSPORT_DB_USER` | The database user. | `transport` |
| `TRANSPORT_DB_PASSWORD` | The database password. | empty |
| `TRANSPORT_TIME_ZONE` | The time zone departure times are in, e.g. `Europe/Amsterdam`. | the server's own |
| `TRANSPORT_USER_AGENT` | How the app introduces itself to drgl.nl. | `transport-board/1.0` |
| `TRANSPORT_GTFS_RT_URL` | The live vehicle positions feed (GTFS-Realtime). | `https://gtfs.ovapi.nl/nl/vehiclePositions.pb` |
| `TRANSPORT_RECORDING_ENABLED` | Turns the data recorder on. | `false` |
| `TRANSPORT_RECORDING_DIR` | Where the recorder writes its daily files (gzipped after the day ends). | `data` |
| `TRANSPORT_RECORDING_RETENTION_DAYS` | How many days of recordings to keep. | `60` |
| `TRANSPORT_TILES_DIR` | Where the street map's tiles are kept. | `data/tiles` |
| `TRANSPORT_DRGL_BASE_URL` | The address of the departure site. | `https://drgl.nl` |
| `TRANSPORT_PANEL_CACHE_MS` | How long one stop's departures are reused before asking again. | `12000` |
| `TRANSPORT_MAX_RESULTS` | The most departures a board shows. | `12` |
| `TRANSPORT_SCHEDULING_ENABLED` | The background jobs (cache warming, the freshness check, the recorder). | `true` |
| `SERVER_PORT` | The web port. | `8140` |
| `SERVER_ADDRESS` | The address it listens on; it expects a web server in front of it that handles HTTPS. | `127.0.0.1` |
| `MANAGEMENT_SERVER_PORT` | The health check's port, bound to 127.0.0.1. | `8141` |

The sign-in library has a few more settings of its own (where the sign-in page lives when it is not at
`https://auth.<domain>/`, where to ask about a visitor's rights, how long to wait for an answer); they are listed in
the README of the `auth-core` submodule.

## Licence

MIT, see LICENSE.
