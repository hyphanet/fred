# Hyphanet (fred) - build, install locally, run the node in the background.
# Gradle 9 (gradle/wrapper): JDK 17 to 27. For Gradle 8 with JDK 17 to 21 use: make -f Makefile.origin
# Run "make" to see the list of targets. Change the folder on the command line, e.g.
#   make install PREFIX=/opt/hyphanet
# The settings of the running node (watchdog, logs, memory) are in $(PREFIX)/conf/hyphanet.conf.

SELF        := $(firstword $(MAKEFILE_LIST))
# Gradle 9.8+ runs on JDK 17 to 27 (an unsupported JDK fails with "Unsupported class file major version").
JDK_MAX     := 27
WRAPPER     := gradle/wrapper
GRADLE_NAME := Gradle 9

include mk/common.mk
