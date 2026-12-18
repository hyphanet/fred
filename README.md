# Hyphanet

Hyphanet is a platform for censorship-resistant communication and publishing. It is peer-to-peer
software which provides a distributed, encrypted, decentralized datastore. Websites and applications
providing things like forums and chat are built on top of it.

Fred stands for Hyphanet REference Daemon (formerly Freenet REference Daemon).

## Quick start (Linux, FreeBSD, OpenBSD, macOS)

You need `make` and a JDK (the full Java kit, not only the runtime). Check with `javac -version`.
On Debian or Ubuntu, `sudo apt install make openjdk-21-jdk` installs both. The build downloads
Gradle by itself, so the first build needs internet access.

There are two Makefiles. Use the one that fits your JDK:

| File | Gradle | JDK | Use it with |
| --- | --- | --- | --- |
| `Makefile` | 9 (`gradle/wrapper`) | 17 to 27 | `make install` |
| `Makefile.origin` | 8.14 (`gradle/wrapper8`) | 17 to 21 | `make -f Makefile.origin install` |

`make` picks an installed JDK in that range on its own (it looks at `JAVA_HOME`, your `javac`,
`/usr/lib/jvm`, `/usr/local/openjdk*` on FreeBSD, `/usr/local/jdk-*` on OpenBSD and the Java folders
of macOS). `make jdk` shows which one. To choose one yourself, add `JDK=`, for example
`make install JDK=/usr/lib/jvm/java-21-openjdk-amd64`. On FreeBSD and OpenBSD use `gmake`.

    make install     # builds the project and copies it to ~/.local/share/hyphanet
    make start       # starts the node in the background
    make status      # shows whether it runs

Then open <http://127.0.0.1:8888/> in your browser. The first visit shows a short setup wizard.
Stop the node with `make stop`.

To install somewhere else, add `PREFIX=`, for example `make install PREFIX=/opt/hyphanet`, and
use the same `PREFIX` for `make start` and `make stop`.

### What is where

    ~/.local/share/hyphanet/
        lib/     the program (freenet.jar, hyphanet.jar, libraries). make uninstall removes only this.
        conf/    hyphanet.conf: watchdog, logs, memory of the node (-Xmx). wsbridge.conf: the bridge.
        data/    your node: freenet.ini, keys, datastore, downloads. Kept when you update or uninstall.
        logs/    node-2026-12-18.log (one file per day), wsbridge-<date>.log, and the node's own logs
        run/     lock and pid files while the node runs

Logs: a new file every day, a new part (`node-2026-12-18.1.log`) when a file reaches 2 MB, only 5
parts per day, and files older than 14 days are deleted. Change this in `conf/hyphanet.conf`.

### The launcher (instead of the wrapper)

`make start` runs `java -jar lib/hyphanet.jar start`, a small Java program that replaces the
Tanuki wrapper on every system:

- It starts the node with the environment variable `HY_SUPERVISED=1`, so the web interface shows
  the Restart button and no wrapper warning.
- Exit code 100 (Restart in the web interface) starts the node again after 2 seconds.
- A crash restarts it after 5 seconds, doubled up to 5 minutes. It gives up after 10 crashes that
  each came less than 2 minutes after the start. Exit code 0 (Shutdown) or `make stop` ends it.
- Watchdog: 5 minutes after the start it checks the web interface every 60 seconds. After 3 checks
  without an answer it writes a thread dump to the log, stops Java and starts it again.
- `make dump` and the thread dump button write all stack traces to the node log.

All of these numbers are settings in `conf/hyphanet.conf`; the comments there explain each one.
The node updates itself only through `make update` (auto-update stays off). Starting at boot is not
part of this; run `make start` from your session start-up if you want it.

| Command | What it does |
| --- | --- |
| `make` | lists all commands |
| `make build` | compiles and collects the jar files in `build/output` |
| `make test` | runs all tests |
| `make install` / `make uninstall` | copies or removes the program (node data, settings and logs are kept) |
| `make start` / `stop` / `restart` / `status` / `logs` / `dump` | controls the node in the background |
| `make bridge-start` / `bridge-stop` / `bridge-status` | controls the optional WebSocket bridge |
| `make portable` | `build/dist/hyphanet-<build>-portable.zip` and `.tar.gz` |
| `make installer` | an installer with its own Java for the system you run it on |
| `make check-update` / `make update` | checks git for new commits / pulls, installs and restarts |
| `make clean` | removes build output |

Updating: `make update` (or `git pull`, then `make install` and `make restart`).

### Packages for other systems

| System | Command | Result in `build/dist` | Needs |
| --- | --- | --- | --- |
| Linux | `make installer` | `hyphanet_0.7.<build>_amd64.deb` (or `.rpm`) | `fakeroot` for .deb, `rpm-build` for .rpm |
| macOS | `make installer` | `Hyphanet-1.0.<build>.dmg` | nothing more |
| Windows | `gradlew.bat installer` | `Hyphanet-0.7.<build>.exe` | [WiX Toolset](https://wixtoolset.org) on `PATH` |
| FreeBSD, OpenBSD, any | `make portable` | `hyphanet-<build>-portable.tar.gz` and `.zip` | Java 17+ on the computer that runs it |

The installers bring their own Java and add two menu entries with icons: **Hyphanet** (starts the
node if needed and opens the web interface) and **Hyphanet Stop**. Their data is in
`~/.local/share/hyphanet` (Linux), `~/Library/Application Support/Hyphanet` (macOS) or
`%LOCALAPPDATA%\Hyphanet` (Windows). `-PinstallerType=app-image` makes a folder instead of an installer.
The portable archive contains `README.txt` with the steps for FreeBSD and OpenBSD. The icons are in
`packaging/icons`.

## Web interface

The web interface has one theme, Modern: sidebar menu, status bar that stays in view, light and
dark mode that follows your system, and a layout that works on small screens. It uses no files from
outside the node. Details are in [MODERNIZATION.md](MODERNIZATION.md).

## WebSocket bridge (optional)

Off until you run `make bridge-start`. It creates `~/.local/share/hyphanet/conf/wsbridge.conf` with
a random access token. See [MODERNIZATION.md](MODERNIZATION.md) for the protocol and the security
settings.

## Testing

    make test

To run only some tests, use Gradle directly, for example

    ./gradlew test --tests '*M3UFilterTest'

### Run your changes as node

`make install` followed by `make restart` runs your build.

To override values set in `build.gradle` put them into [the file](https://docs.gradle.org/8.14.3/userguide/build_environment.html)
`gradle.properties` in the format `variable = value`. For instance:

    org.gradle.parallel = true
    org.gradle.daemon = true
    org.gradle.jvmargs=-Xms256m -Xmx1024m
    org.gradle.configureondemand=true

    tasks.withType(Test)  {
      maxParallelForks = Runtime.runtime.availableProcessors()
    }

## Contributing

See our [contributor guidelines](CONTRIBUTING.md).

### Get in contact

* Ask the [development mailing list](https://www.hyphanet.org/pages/help.html#mailing-lists)
  or join us in [IRC](https://web.libera.chat/?nick=Rabbit|?#freenet) - `#freenet` on
  `irc.libera.chat`.
* You can file problems in the [bug tracker](https://freenet.mantishub.io/my_view_page.php).

## Add a new dependency

All dependencies must be available via Hyphanet, so it must be added to
dependencies.properties.

- Add it to build.gradle dependencies *and* dependencyVerification.
  Run `./gradlew jar --debug` to find files that fail the
  verification.
- fcpupload {dependencyfile.jar}
- add it to all installers: wininstaller-innosetup, java_installer, mactray. Search for `jna-platform` to find out where to put and register the dependency.
- add dependency and the CHK to `dependencies.properties`.
- update `scripts/update.sh` and `res/wrapper.conf` and `res/unix/run.sh` in java_installer to include the dependency.

With the example of pebble: The filename is just the jarfile. The key is what fcpupload returns. Size is `wc -c filename.jar`, sha256 is `sha256sum filename.jar`, order is where it should be put in `wrapper.conf` in wrapper.java.classpath.

```
pebble.version=3.1.5
pebble.filename=pebble-3.1.5.jar
pebble.filename-regex=pebble-*.jar
pebble.key=CHK@y~p8HMUVXmVgfSnrmUyu2UNXMO9uMDHS5nwo2YuOKvw,yzwLFP0GXa8RjwRpicQCPFKNggDXLkTQKH8nISe0qUY,AAMC--8/pebble-3.1.5.jar
pebble.size=318169
pebble.sha256=85e77f9fd64c0a1f85569db8f95c1fb8e6ef8b296f4d6206440dc6306140c1a1
pebble.type=CLASSPATH
pebble.order=4
```

## Licensing
Hyphanet is under the GPL, version 2 or later - see LICENSE. We use some
code under the Apache license version 2 (mostly apache commons stuff), and some
modified BSD code (Mantissa). All of which is compatible with the GPL, although
arguably ASL2 is only compatible with GPL3. Some plugins are GPL3.
