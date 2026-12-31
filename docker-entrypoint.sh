#!/bin/sh
# Docker creates the data folders for root, and so did older versions. This hands them to the user "app" and then runs the
# server as that user, so that a hole in the server does not give away the whole container.
set -e

if [ "$(id -u)" = 0 ]; then
	find /app/data /app/logs /app/.config /app/plugins ! -user app -exec chown -h app:app {} + ||
		echo "Some data folders could not be handed to the user app, the server may fail to write there" >&2
	export HOME=/tmp
	exec setpriv --reuid=app --regid=app --clear-groups --no-new-privs "$0" "$@"
fi

exec java "-Xms$JAVA_XMS" "-Xmx$JAVA_XMX" $JAVA_OPTS -cp "server.jar:lib/*" com.osuserverlist.bjar.App "$@"
