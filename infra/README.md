# Running the Stow server yourself

These notes cover the server: the API, the helper web app and the print pages.
It runs as Docker containers started from one Compose file
([ADR-0010](../docs/adr/0010-hosting.md)). The owner's trial runs it the same
way on his NAS.

## What is in this folder

| File | What it is |
| - | - |
| `Dockerfile` | Builds the server image (amd64 and arm64). The server runs as a non-root user. |
| `docker-compose.yml` | Starts the server, the Caddy reverse proxy and, if you ask for it, a MariaDB. |
| `Caddyfile` | Caddy's settings: HTTPS for your domain, passed on to the server. |
| `.env.example` | Template for your settings. Holds no passwords. |

## What you need

- A machine with Docker and Docker Compose 2.20 or newer (a NAS is fine).
- A domain or dynamic DNS name that points to your home connection, with
  ports 443 and 80 forwarded to this machine. Port 80 is only for renewing the
  certificate. Do not use a tunnel that ends HTTPS at someone else (for
  example Cloudflare Tunnel): task text would pass through them unencrypted.
- An SMTP account for sign-in emails, preferably with an EU provider.
- MariaDB 11.4 or newer: your existing one, or the bundled one.

## The server must only be reachable through the reverse proxy

Always run the server behind a reverse proxy: Caddy from this Compose file,
or the reverse proxy your NAS already has. Never forward a port straight to
the server (port 8080).

Why: the limit on sign-in emails per IP address (AC-9) trusts the rightmost
`X-Forwarded-For` entry, which the reverse proxy adds. A client that reaches
the server directly could write that header itself and get around the limit.
That is why the Compose file publishes port 8080 only on `127.0.0.1`.

If you use your NAS's own reverse proxy instead of Caddy, point it at
`http://127.0.0.1:8080`, end HTTPS there, and make sure it adds the client's
address as the last `X-Forwarded-For` entry (most proxies do; in nginx this is
`$proxy_add_x_forwarded_for`).

## Set up

1. Copy the template and fill it in. Run this in the `infra` folder:

   ```sh
   cp .env.example .env
   ```

   Set your domain (`STOW_DOMAIN`, `STOW_PUBLIC_BASE_URL`), the database
   settings and the SMTP settings. Choose long random passwords. `.env` is
   ignored by git; never commit it or send it to anyone.

2. Start the containers, in one of two ways.

   **With the bundled MariaDB** (for people who don't already run one). Keep
   `STOW_DB_URL=jdbc:mariadb://mariadb:3306/stow` and set
   `MARIADB_ROOT_PASSWORD`:

   ```sh
   docker compose --profile mariadb up -d
   ```

   The database and its user are created the first time, in the
   `mariadb-data` volume.

   **With an existing MariaDB** (for example the one on your NAS). Create a
   database `stow` (character set `utf8mb4`) and a user with full rights on
   it only. Set `STOW_DB_URL`, `STOW_DB_USER` and `STOW_DB_PASSWORD`; the
   host in `STOW_DB_URL` must be reachable from the container, for example
   the NAS's LAN address. Never expose MariaDB to the internet. Then:

   ```sh
   docker compose up -d
   ```

   If your NAS has its own reverse proxy, start only the server and leave
   Caddy out: `docker compose up -d stow`.

3. The server creates and updates its tables itself when it starts. If the
   database cannot be reached at start, the server stops and Docker starts it
   again until it can.

## Check that it works

```sh
docker compose ps
curl http://127.0.0.1:8080/health
```

`/health` answers with the server version and whether the database is
reachable, for example `{"version":"0.1.0","databaseReachable":true}`. The
Compose health check calls it every 30 seconds; `docker compose ps` shows the
`stow` container as `healthy` when the database is reachable. From outside,
`https://<your domain>/health` should give the same answer.

## Sign-in links that open the app

The sign-in email holds a link `<STOW_PUBLIC_BASE_URL>/sign-in?token=…`. On a
phone with Stow installed, the link can open the app directly. For that the
server serves two small files, built from four optional settings in `.env`.
They are your own app settings, not part of the repository: without them the
files answer 404, the link opens a short page that says to open it on the
phone or paste it into the app, and pasting the link into the app always
works.

- `STOW_APPLE_TEAM_ID`: your Apple Developer Team ID (10 characters), shown
  under *Membership details* at developer.apple.com/account.
- `STOW_IOS_BUNDLE_ID`: the bundle identifier of your iOS build, as set in
  Xcode and App Store Connect.
- `STOW_ANDROID_PACKAGE_NAME`: the application id of your Android build.
- `STOW_ANDROID_CERT_SHA256`: the SHA-256 fingerprint of the certificate the
  Android app is signed with, as `AB:CD:…`. Get it with
  `keytool -list -v -keystore <your keystore>`, or, when Google Play signs
  the app, from *App signing* in Play Console.

With both Apple settings set, `https://<your domain>/.well-known/apple-app-site-association`
is served (iOS universal links); with both Android settings set,
`https://<your domain>/.well-known/assetlinks.json` is served (Android App
Links). Both must be reachable over HTTPS on the domain in
`STOW_PUBLIC_BASE_URL`, without a redirect. Restart the server after changing
them: `docker compose up -d stow`.

The `/sign-in` page shows nothing about any account, never shows the token
and loads nothing from other sites. The server does not log the token.

## The helper web app

The image holds the helper web app. When the server runs, the web app is at
`https://<your domain>/helper`. The page loads nothing from other sites.

To turn it off, add this line to `.env`, with nothing after the `=`, and run
`docker compose up -d stow`:

```sh
STOW_HELPER_WEB_DIR=
```

Then `/helper` does not exist. To turn it on again, remove the line and run the
same command.

The trial gate still holds: do not give the address to anyone else until the
owner has used the app himself and recorded the result in
`specs/trial-readiness.md` (see "Before anyone else uses it" below).

`STOW_PUBLIC_BASE_URL` must be the exact address people open: the server refuses
changes from the web app when the browser names another address.

## Logs

The server writes its logs to the folder in `STOW_LOG_DIR`. The image sets it
to `/var/log/stow`, which is kept in the `stow-logs` volume. Log files roll
over daily and are kept 7 days. They hold no task text, notes or email
addresses. To read them:

```sh
docker compose logs stow
docker compose exec stow ls /var/log/stow
```

## Updating

Pull the latest code and rebuild: `docker compose build` then
`docker compose up -d` (add `--profile mariadb` if you use the bundled
database). Keep Docker, the NAS and MariaDB patched as well.

## Backups

Back up the database every night with `mariadb-dump`, encrypt the dump, keep
a copy off the machine (a second disk or a location in the EU) and keep 14
days. Test a restore once before you rely on it (ADR-0010).

## Before anyone else uses it (trial gate)

Do not give testers an Android APK download link, TestFlight external access
or the public helper URL until the owner has used the app himself and
recorded the result in `specs/trial-readiness.md`.
Running the server for yourself is fine; sharing it is not, until then.
