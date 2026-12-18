Hyphanet, portable version
==========================

Runs on every system with Java 17 or newer: Linux, FreeBSD, OpenBSD, macOS, Windows.

1. Install Java 17 or newer if you do not have it (check with: java -version)
     FreeBSD:  sudo pkg install openjdk21
     OpenBSD:  doas pkg_add jdk%21      (then use /usr/local/jdk-21/bin/java)
     Debian:   sudo apt install openjdk-21-jre
     macOS:    brew install openjdk@21
2. Unpack this archive where Hyphanet should live, for example in your home folder.
3. Start the node:
     java -jar hyphanet/lib/hyphanet.jar start
4. Open http://127.0.0.1:8888/ in your browser. The first visit shows a short setup wizard.

Commands (all: java -jar hyphanet/lib/hyphanet.jar <command>)
  start | stop | restart | status   control the node in the background
  logs                              the end of today's node log
  dump                              write a thread dump to the node log
  bridge-start | bridge-stop        the optional WebSocket bridge
  help                              all commands

Folders inside hyphanet/
  lib/    the program
  conf/   hyphanet.conf: watchdog, logs, memory of the node (-Xmx). Read the comments in it.
  data/   your node: keys, datastore, downloads. Keep it when you update.
  logs/   one log file per day (node-2026-12-18.log), deleted after 14 days
  icons/  icons for a menu entry or desktop shortcut

Update: stop the node, replace hyphanet/lib with the lib folder of the new archive, start again.
