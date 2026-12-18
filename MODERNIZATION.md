# Hyphanet modernization

This update makes Hyphanet easier to use, easier to maintain and safer to build on. The node-to-node protocol and FCP are unchanged. The only removal is the set of older web interface themes.

Scope for now: Linux only. Windows and macOS come after Linux is fully working.

## Status

| Part | State | Notes |
| --- | --- | --- |
| Modern theme, now the only theme | Finished on Linux | Checked in a browser on a test node: light, dark, small screen. The 24 older themes and the CSS only they used are removed. |
| WebSocket bridge | Finished, not security reviewed | 17 automated tests pass. Also checked against a real node with an independent client. |
| Makefile: build, test, local install, start and stop of node and bridge | Finished on Linux | Tested: install, start, status, stop, bridge start and stop. |
| Java launcher instead of the Tanuki wrapper (`freenet.launcher`) | Finished on Linux | Tested with a real node on JDK 17, 21 and 27: start, stop, Restart button (exit 100), thread dump button, crash restart, hang watchdog, bridge. |
| Native installers with their own Java runtime | Linux .deb tested; macOS .dmg and Windows .exe not yet built | jpackage, see `packaging/packaging.gradle`. Portable zip/tar.gz for FreeBSD and OpenBSD (not yet run on a BSD). |
| Replay tests of recorded FCP sessions | Planned | Nothing recorded yet. |
| Automatic builds on Linux | Planned | No CI file yet. |
| Old and new node side by side | Planned | |
| Core cleanup (splitting large classes, removing dead code) | Planned | Only the theme list in `PageMaker.java` was reduced to one entry. |
| Windows and macOS installers and CI | Planned | After Linux. |
| Security review of the bridge | Planned | Until done, treat the bridge as unreviewed. |

## Compatibility

- Network: no change to node-to-node code.
- FCP: no change. The bridge connects to the normal FCP port like any other client.
- User data: nothing is migrated or rewritten.
- Settings: `fproxy.css` now has one value, `modern`. Any other stored value (for example `winterfacey`) falls back to it, so old configuration files keep working.

## Modern theme

Plain HTML, CSS and JavaScript, no external assets.

- Files: `src/freenet/clients/http/staticfiles/themes/modern/theme.css` and `script.js`.
- Code change: the theme list in `PageMaker.java` has this single entry, and pages now send a viewport meta tag.
- Layout: sidebar, status bar fixed at the bottom, card style boxes, light and dark mode that follows the system, drawer menu below 800 px.
- Optional JavaScript (the page works without it): light/dark toggle (remembered), folding of long boxes (remembered), row filter for tables of more than 8 rows, copy buttons next to CHK/SSK/USK keys, `/` to focus the first input and `Esc` to leave it.

It is the default; there is nothing to choose.

## WebSocket bridge (optional, off unless you start it)

It runs as its own program and connects to FCP like any client, so the node is not changed.

Start it:

    make bridge-start     # and make bridge-stop, make bridge-status

On first start it creates `wsbridge.conf` in the node data directory (owner-only permissions) with a random token. All settings are in that file, nothing is exported or passed as flags.

Defaults: listens on `127.0.0.1:9482`, path `/fcp`, connects to FCP at `127.0.0.1:9481`.

Protocol (JSON text frames, one FCP message per event):

- Client first frame: `{"t":"auth","app":"<token>"}`. To resume: add `"session":"<id>","ack":<last seq received>`.
- Server answers `{"t":"ready","session":...,"resumed":...,"lastClientId":...}`.
- Client sends `{"t":"fcp","id":1,"name":"ClientHello","fields":{...}}`. Ids count up from 1.
- Server sends `{"t":"fcp","seq":1,"name":"NodeHello","fields":{...}}`.
- Data: a message with data carries `"chunks":N`, followed by N frames `{"t":"chunk","id"|"seq":...,"i":k,"b64":"..."}` of up to 32 KiB. `DataLength` is set by the bridge.
- Acks are cumulative: `{"t":"ack","n":N}` in both directions. The bridge keeps unacknowledged events, resends them after `retryMillis`, and replays them when a client resumes within `resumeSeconds`.

Protocol note: the login model follows Rennari (app token, first-frame auth for browsers, close code 4001, Origin check with HTTP 403). The frame names above are this bridge's own; they have not been compared with the Rennari wire format and may need aligning.

Security:

- Local only by default. A non-local `bind` is refused unless `tlsKeystore` is set (wss://).
- Login before anything else; the token is compared in constant time; a wrong token waits one second and closes with 4001.
- Origin allowlist (`allowedOrigins`). A request with an Origin that is not listed gets 403. A request with no Origin header (not a browser) is allowed but still needs the token.
- Limits: message size (1 MiB), connections (8), login timeout (10 s), idle timeout (300 s), unacknowledged data per session (16 MiB; the bridge stops reading from FCP until the client acknowledges).
- Known limit: a single FCP message with data larger than `maxPendingBytes` closes the session. For big files use FCP with `ReturnType=disk`.
- Text frames only; binary frames are refused.

## Name

User-visible text now says Hyphanet: the English texts, page titles, start banner, default bookmark names, README and jar manifest. Java packages (`freenet.*`), file names such as `freenet.ini` and `freenet.jar`, the FCP protocol and other languages are unchanged, so existing nodes and clients keep working. Other language files still say Freenet and are planned.

The logo is `themes/modern/logo.png` (the original rabbit), used by the theme in light and dark mode. `staticfiles/freenetjs` is compiled browser code (GWT) loaded by the node for progress bars; it is needed and is rebuilt from `generator/js`, so it keeps its name.

## Build and run (Linux)

Everything goes through `make`; see the README for the table of commands. Node data is kept in `~/.local/share/hyphanet/data`, settings in `conf/`, logs in `logs/` (change the folder with `PREFIX=`).

## Tests

    make test
    ./gradlew test --tests 'freenet.clients.wsbridge.*'     # bridge only

## Testing safely

All work was tried on a throw-away test node with fresh keys in a temporary directory, never on a node with real keys.
