# Hyphanet (fred) - the targets shared by Makefile (Gradle 9) and Makefile.origin (Gradle 8).
# Not used alone: Makefile and Makefile.origin set JDK_MAX and WRAPPER, then include this file.
# GNU make (on FreeBSD and OpenBSD: gmake, or use the portable archive, see README.md).

PREFIX ?= $(HOME)/.local/share/hyphanet
LIB    := $(PREFIX)/lib
DATA   := $(PREFIX)/data
LOGS   := $(PREFIX)/logs
CONF   := $(PREFIX)/conf

# Pick the first usable JDK 17 to $(JDK_MAX): JAVA_HOME, the default javac, then the usual folders of
# Linux, FreeBSD, OpenBSD and macOS. Choose one yourself with: make JDK=/path/to/jdk
ifeq ($(origin JDK),undefined)
JDK := $(shell j=$$(command -v javac 2>/dev/null) && j=$$(readlink -f "$$j" 2>/dev/null || echo "$$j"); \
  for d in "$$JAVA_HOME" "$${j%/bin/javac}" /usr/lib/jvm/* /usr/local/openjdk* /usr/local/jdk-* \
  /Library/Java/JavaVirtualMachines/*/Contents/Home /opt/homebrew/opt/openjdk*/libexec/openjdk.jdk/Contents/Home \
  /usr/local/opt/openjdk*/libexec/openjdk.jdk/Contents/Home; do \
  [ -n "$$d" ] && [ -x "$$d/bin/javac" ] || continue; \
  v=$$("$$d/bin/javac" -version 2>&1 | sed 's/[^0-9]*\([0-9][0-9]*\).*/\1/'); \
  if [ "$$v" -ge 17 ] 2>/dev/null && [ "$$v" -le $(JDK_MAX) ]; then echo "$$d"; break; fi; done)
endif
JAVA   := $(JDK)/bin/java
GRADLE := JAVA_HOME="$(JDK)" "$(JAVA)" -Xmx64m -cp $(WRAPPER)/gradle-wrapper.jar org.gradle.wrapper.GradleWrapperMain --no-daemon -q
LAUNCH := "$(JAVA)" -Dhyphanet.home="$(PREFIX)" -jar "$(LIB)/hyphanet.jar"

# Opennet bootstrap nodes
SEEDS_URL  ?= https://raw.githubusercontent.com/hyphanet/java_installer/refs/heads/next/offline/seednodes.fref
SEEDS_FILE ?= seeds/seednodes.fref


.DEFAULT_GOAL := help
.PHONY: help jdk build test install uninstall seeds seeds-update check-update update \
        start stop restart status logs dump bridge-start bridge-stop bridge-status \
        portable installer package clean installed old-stop


help:
	@echo "Build ($(GRADLE_NAME), JDK 17 to $(JDK_MAX))"
	@echo "  make build           compile and collect the jar files in build/output"
	@echo "  make test            run all tests"
	@echo "  make jdk             show the JDK that is used"
	@echo "  make clean           remove build output"
	@echo "Install (into $(PREFIX))"
	@echo "  make install         build and copy the program to lib/, create conf/ data/ logs/"
	@echo "  make uninstall       remove lib/ (your node data, settings and logs are kept)"
	@echo "  make seeds           copy seeds/seednodes.fref (opennet bootstrap nodes) into data/"
	@echo "  make seeds-update    download a fresh seeds/seednodes.fref (then commit it)"
	@echo "Updates (from git, the node updates itself only through this)"
	@echo "  make check-update    tell if the upstream branch has new commits"
	@echo "  make update          git pull, rebuild, install and restart the node"
	@echo "Node"
	@echo "  make start | stop | restart | status | logs | dump"
	@echo "  (start runs the Java launcher: restarts the node after a crash or hang, one log file per day)"
	@echo "WebSocket bridge (optional, off until started)"
	@echo "  make bridge-start | bridge-stop | bridge-status"
	@echo "Packages (in build/dist)"
	@echo "  make portable        zip and tar.gz for every system with Java 17+ (also FreeBSD, OpenBSD)"
	@echo "  make installer       installer with its own Java for this system (.deb/.rpm, .dmg, .exe)"
	@echo "  make package         both"


jdk:
	@test -n "$(JDK)" && test -x "$(JAVA)" || { echo "No JDK 17 to $(JDK_MAX) found. Install one (for example openjdk 21) or run: make JDK=/path/to/jdk"; exit 1; }
	@echo "JDK $(JDK) ($$("$(JAVA)" -version 2>&1 | head -n 1)), $(GRADLE_NAME)"


build: jdk
	@$(GRADLE) jar copyRuntimeLibs >/dev/null 2>&1 || $(GRADLE) jar copyRuntimeLibs
	@echo "Built: $$(ls build/output/*.jar | wc -l | tr -d ' ') jar files in build/output"


test: jdk
	@$(GRADLE) test
	@echo "All tests passed"


install: build old-stop
	@mkdir -p "$(LIB)"
	@rm -f "$(LIB)"/*.jar
	@cp build/output/* "$(LIB)/"
	@$(LAUNCH) setup
	@echo "Installed in $(PREFIX). Start the node with: make start"


# A node started by the earlier shell supervisor of this Makefile (data/node.pid) is stopped once.
old-stop:
	@if [ -f "$(DATA)/node.pid" ] && kill -0 "$$(cat "$(DATA)/node.pid")" 2>/dev/null; then \
	    touch "$(DATA)/node.stop"; \
	    [ -f "$(DATA)/node.jvm.pid" ] && kill "$$(cat "$(DATA)/node.jvm.pid")" 2>/dev/null; \
	    i=0; while [ $$i -lt 60 ] && kill -0 "$$(cat "$(DATA)/node.pid")" 2>/dev/null; do sleep 1; i=$$((i+1)); done; \
	    echo "Stopped the node of the earlier shell supervisor"; fi; \
	rm -f "$(DATA)/node.pid" "$(DATA)/node.jvm.pid" "$(DATA)/node.stop"


installed:
	@test -f "$(LIB)/hyphanet.jar" || { echo "Not installed yet. Run: make install"; exit 1; }
	@test -x "$(JAVA)" || { echo "No JDK 17 to $(JDK_MAX) found. Run: make JDK=/path/to/jdk"; exit 1; }


seeds:
	@mkdir -p "$(DATA)"
	@test -f "$(SEEDS_FILE)" || $(MAKE) -f $(SELF) --no-print-directory seeds-update
	@cp "$(SEEDS_FILE)" "$(DATA)/seednodes.fref"
	@echo "Seed nodes copied to $(DATA)/seednodes.fref"


seeds-update:
	@mkdir -p "$(dir $(SEEDS_FILE))"
	@if curl -fsSL -o "$(SEEDS_FILE).tmp" "$(SEEDS_URL)"; then \
	    mv "$(SEEDS_FILE).tmp" "$(SEEDS_FILE)"; echo "Updated $(SEEDS_FILE). Commit it."; \
	else rm -f "$(SEEDS_FILE).tmp"; echo "Could not download $(SEEDS_URL)"; exit 1; fi


check-update:
	@git fetch -q && n=$$(git rev-list --count HEAD..@{u}); \
	if [ "$$n" -gt 0 ]; then echo "$$n new commit(s) upstream. Run: make update"; else echo "Up to date"; fi


update:
	@git pull --ff-only
	@$(MAKE) -f $(SELF) --no-print-directory install
	@$(MAKE) -f $(SELF) --no-print-directory restart


uninstall: old-stop
	@if [ -f "$(LIB)/hyphanet.jar" ]; then $(LAUNCH) bridge-stop >/dev/null; $(LAUNCH) stop; fi
	@rm -rf "$(LIB)"
	@echo "Removed $(LIB). Kept: $(DATA) (node), $(CONF) (settings), $(LOGS) (logs)"


start: installed
	@$(LAUNCH) start

stop: installed
	@$(LAUNCH) stop

restart: installed
	@$(LAUNCH) restart

status: installed
	@$(LAUNCH) status || true

logs: installed
	@$(LAUNCH) logs

dump: installed
	@$(LAUNCH) dump

bridge-start: installed
	@$(LAUNCH) bridge-start

bridge-stop: installed
	@$(LAUNCH) bridge-stop

bridge-status: installed
	@$(LAUNCH) bridge-status || true


portable: jdk
	@$(GRADLE) portable >/dev/null 2>&1 || $(GRADLE) portable
	@echo "Built: $$(cd build/dist && ls hyphanet-*-portable.* | tr '\n' ' ')in build/dist"

installer: jdk
	@$(GRADLE) installer
	@echo "Built in build/dist: $$(cd build/dist && ls | grep -v portable | tr '\n' ' ')"

package: portable installer


clean:
	@rm -rf build
	@echo "Removed build output"
